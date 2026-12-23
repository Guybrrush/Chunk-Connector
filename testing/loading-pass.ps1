# Does a linked region actually load and unload the way the mod claims?
#
# The visual pass photographs what the mod DRAWS. This asserts what it DOES, which is the part that
# matters and the part no screenshot can show. Every assertion reads `/ckc inspect`, whose numbers
# come from ChunkDebugTracker.stateAt - the chunk's own ticket level, read out of the chunk map
# rather than out of anything this mod believes about itself.
#
# THREE THINGS THAT WOULD MAKE A RESULT WORTHLESS, all guarded below:
#
#   Spawn chunks.  The overworld holds an area around world spawn loaded forever. A region built
#                  near spawn reads as loaded whatever the mod does. Everything here happens a
#                  hundred chunks out.
#   Distance.      "Far away" has to be past simulation distance plus the preload margin, or the
#                  region never had a chance to sleep. Simulation distance is pinned low instead,
#                  so the trip is short and the margin is still cleared.
#   Teleporting.   Fine for "did it sleep and wake". NOT fine for "did it wake on one tick":
#                  arriving by teleport is the documented weak path, since the player's own ticket
#                  is already there when the region first evaluates. Nothing here claims same-tick.
#
# Usage:  loading-pass.ps1

param(
    # AN EMPTY DEFAULT, RESOLVED IN THE BODY, and that is not a style choice.
    #
    # $PSScriptRoot is an EMPTY STRING inside a param() block under `powershell -File`; it
    # only becomes this script's directory once execution reaches the body. Measured both ways
    # with a probe that printed it from each place. So the obvious spelling of this default -
    # `$RunDir = (Join-Path $PSScriptRoot '../run')` - does not fall back to ../run. It throws
    #
    #     Join-Path : Cannot bind argument to parameter 'Path' because it is an empty string.
    #
    # the moment -RunDir is omitted, which is the one case the default exists for. It never
    # fired because every caller in Version-Runner passes -RunDir; it was found when a new
    # script gave a SECOND parameter the same shape, and that one had no caller to hide it.
    [string] $RunDir = '',
    [string] $HarnessHost = '127.0.0.1',
    [int]    $Port = 25800
)

# Version 3 so that reading a property or key that does not exist throws instead of returning
# $null - see twoplayer-pass.ps1, where a mistyped key turned a passing check into a failing one
# with a plausible-looking zero printed next to it.
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version 3

# THE DEFAULT ITSELF, here in the body where $PSScriptRoot is real. See the param block.
if (-not $RunDir) { $RunDir = (Join-Path $PSScriptRoot '../run') }

# The inspect reader, shared with the other passes so the four cannot drift.
. (Join-Path $PSScriptRoot 'regions.ps1')

$client = New-Object System.Net.Sockets.TcpClient
$client.Connect($HarnessHost, $Port)
$stream = $client.GetStream()
$stream.ReadTimeout = 120000
$writer = New-Object System.IO.StreamWriter($stream, (New-Object System.Text.UTF8Encoding $false))
$writer.AutoFlush = $true
$reader = New-Object System.IO.StreamReader($stream, [System.Text.Encoding]::UTF8)

$script:Failures = 0

function Send-Verb {
    param([string] $Verb, [switch] $Quiet)
    $writer.WriteLine($Verb)
    $reply = $reader.ReadLine()
    if (-not $Quiet) { Write-Host ("  {0,-34} {1}" -f $Verb, $reply) }
    return $reply
}

function Check {
    param([string] $What, [bool] $Ok, [string] $Detail)
    if ($Ok) { "  PASS  $What" }
    else { "  FAIL  $What  ($Detail)"; $script:Failures++ }
}

# Runs inspect and hands back its lines. The harness escapes newlines, so they come back as one
# reply and are split here.
function Get-Inspect {
    param([int] $Radius = 4)
    Send-Verb 'chat clear' -Quiet | Out-Null
    Send-Verb ("cmd ckc inspect " + $Radius) -Quiet | Out-Null
    Send-Verb 'wait 4' -Quiet | Out-Null
    $reply = Send-Verb 'chat 40' -Quiet
    $body = $reply -replace '^OK ', ''
    return ($body -split '\\n') | Where-Object { $_ -match '\[ckc\]' }
}

function Region-Counts {
    param([string[]] $Lines, [int] $Index = 1)
    $line = $Lines | Where-Object { $_ -match "region $Index/" } | Select-Object -First 1
    if (-not $line) { return $null }
    $m = [regex]::Match($line, 'chunks=(\d+) unloaded=(\d+) loaded=(\d+) block=(\d+) entity=(\d+)')
    if (-not $m.Success) { return $null }
    return @{
        Chunks   = [int] $m.Groups[1].Value
        Unloaded = [int] $m.Groups[2].Value
        Loaded   = [int] $m.Groups[3].Value
        Block    = [int] $m.Groups[4].Value
        Entity   = [int] $m.Groups[5].Value
    }
}

# One cell of the printed grid, by chunk coordinate.
function Grid-State {
    param([string[]] $Lines, [int] $ChunkX, [int] $ChunkZ)
    if (-not $Lines) { return $null }
    $header = $Lines | Where-Object { $_ -match 'inspect centre=' } | Select-Object -First 1
    $h = [regex]::Match($header, 'centre=(-?\d+),(-?\d+) .*radius=(\d+)')
    if (-not $h.Success) { return $null }
    $centreX = [int] $h.Groups[1].Value
    $radius = [int] $h.Groups[3].Value
    $row = $Lines | Where-Object { $_ -match ("z=" + $ChunkZ + " ") } | Select-Object -First 1
    if (-not $row) { return $null }
    $cells = ([regex]::Match($row, 'z=-?\d+ (.+)$')).Groups[1].Value
    $column = $ChunkX - ($centreX - $radius)
    if ($column -lt 0 -or $column -ge $cells.Length) { return $null }
    return $cells[$column]
}

# Region-Total is in regions.ps1 now, dot-sourced at the top of this file. It reads the "N" in
# "region 1/N" exactly as this copy did, and cross-checks it against the number of lines that
# actually arrived - a disagreement means the chat buffer truncated the output, which used to be
# invisible here.

# WAIT FOR THE TITLE SCREEN, and do it by the clock rather than by ticking.
#
# `leave` schedules the disconnect and answers immediately. The disconnect itself saves the world
# and halts the integrated server, which takes however long it takes. A fixed `wait` here deleted
# the save folder mid-save on the first attempt and wedged the client thread hard enough that it
# had to be killed from outside.
#
# `wait` is no good for this either: it runs on the client thread, which is the thread doing the
# shutting down. Wall-clock polling of `status` is the only honest way to know the world has gone.
#
# Both conditions matter. A client that is still booting has no level either, so `level=none`
# alone is satisfied by the Mojang splash; the overlay is what is actually in the way.
function Wait-ForTitle {
    for ($i = 0; $i -lt 150; $i++) {
        Start-Sleep -Milliseconds 700
        $s = Send-Verb 'status' -Quiet
        if ($s -match 'level=none' -and $s -match 'overlay=none') {
            '  back at the title screen'
            return
        }
    }
    throw 'client never came back to the title screen after leave'
}

# WAIT FOR THE WORLD, do not guess at how long it takes.
#
# This was `wait 160`, which is a guess about a machine. Opening a world that already exists on
# disk is slower than creating an empty one, and a busy machine is slower than an idle one. The
# visual pass learned this the expensive way: when its guess ran short the very next verb got
# `ERR no player - not in a world` and the pass died at the point where it was about to measure
# the thing it exists to measure.
#
# The player appearing in `status` is the world being ready, by definition, and it is what every
# verb afterwards actually depends on.
function Wait-ForWorld {
    param([int] $MaxTicks = 1200)
    $waited = 0
    while ($waited -lt $MaxTicks) {
        Send-Verb 'wait 20' -Quiet | Out-Null
        $waited += 20
        $s = Send-Verb 'status' -Quiet
        if ($s -match 'level=minecraft:' -and $s -match ' x=-?[\d.]+') { return $waited }
    }
    throw "world never finished loading: no player after $MaxTicks ticks"
}

# Every ERROR or WARN in the game log that names this mod, optionally only those past a line
# already seen. Read twice: once after startup, and once after the world is reopened, which is
# when a persistence fault announces itself.
#
# Deliberately broad - any ERROR or WARN naming this mod. A narrower pattern would have to predict
# the next format change's wording, which is precisely what cannot be predicted.
#
# WITH EXACTLY ONE EXCLUSION BEYOND THE BANNER, and it is a loader difference rather than a
# judgement call. Forge keeps the server config inside the world, at
# <world>/serverconfig/chunkconnector-server.toml, and this pass deletes the world every run - so
# Forge writes that file from the spec on every single run and says so at WARN:
#
#     [ForgeConfigSpec/CORE]: Configuration file .\saves\ckc-loading\serverconfig\
#     chunkconnector-server.toml is not correct. Correcting
#
# "Correcting" there means "creating", which is why it cannot be fixed at the source the way the
# NeoForge config noise can: there is no stale file to remove, and the world has to exist before
# the directory does. A warning that fires on every run regardless of what the mod does carries no
# information, and leaving it in would mean this assertion could never pass on Forge.
#
# The exclusion is kept as narrow as the message allows - that logger, that wording, this mod's own
# file - so a different config complaint, including one about a value rather than the file, still
# fails. What it gives up is the case where one of the mod's own defaults fails its own validator,
# which produces this same line; the written file was read back by hand once and matched the
# declared defaults exactly, and asserting that properly belongs in a config pass.
function Get-ModComplaints {
    param([string] $Log, [int] $From = 0)
    if (-not (Test-Path $Log)) { return @() }
    return @(Select-String -Path $Log -Pattern '(ERROR|WARN).*chunkconnector' |
        Where-Object { $_.LineNumber -gt $From } |
        Where-Object { $_.Line -notmatch 'Chunk Connector 0' } |
        Where-Object { $_.Line -notmatch 'ForgeConfigSpec.*chunkconnector-server\.toml is not correct\. Correcting' } |
        ForEach-Object { ($_.Line -replace '^\[[^\]]*\]\s*', '') } |
        Select-Object -Unique)
}

# ---------------------------------------------------------------- setup
#
# Chunk (100,100) is block 1600,1600: far enough out that world spawn holds nothing here.

$homeX = 100 * 16 + 8.5
$homeZ = 100 * 16 + 8.5
$farX = 140 * 16 + 8.5
$farZ = 140 * 16 + 8.5

'--- setup -------------------------------------------------------'
Send-Verb 'ping' | Out-Null
# Self-contained: whatever world the last script left open, this one wants its own. `leave` says so
# harmlessly when there is nothing to leave.
Send-Verb 'leave' | Out-Null

Wait-ForTitle

# A fresh world, or the regions built by the last run are still here and every count is wrong.
# Safe now and only now, with the world closed. Only ever this script's own world, by exact name.
$save = Join-Path $RunDir 'saves\ckc-loading'
if ((Test-Path $save) -and (Split-Path $save -Leaf) -eq 'ckc-loading') {
    Remove-Item $save -Recurse -Force
    '  removed the previous run''s world'
}

# The mod's config goes with it, and for a reason worth writing down.
#
# NeoForge writes this file to match the running version's config spec, and a file written by one
# version is "not correct" to another - 21.1 writes 1144 bytes where 21.0 writes 1097. Each
# rewrites the other's on sight and logs a WARN doing it. The run directory is shared by every
# version the climb tests, so running two versions in turn guarantees that warning, and the
# resources-and-data assertion below reads WARNs as failures. Correctly: it cannot know which
# ones are furniture, and the moment it starts knowing is the moment it stops catching things.
#
# In a real install this happens once, on upgrade, and NeoForge keeps the values it can. Here it
# is pure cross-version noise, so the fix belongs at the source. Only this mod's own file, by
# exact name, and only with no world loaded - the server config is read when the world opens.
#
# TWO NAMES, because 26.3 renamed ModConfig.Type SERVER to SYNCED and the file followed it:
# chunkconnector-server.toml through 26.2, chunkconnector-synced.toml from 26.3. One pass has to
# run on both, so both are named in full rather than found by a glob - a glob in a config
# directory is how a cleanup step ends up deleting somebody else's file.
#
# AND IT SAYS SO WHEN IT REMOVES NOTHING. On 26.3 this step went on looking for the old name,
# matched nothing, and reported nothing: a cleanup that cannot report doing nothing is
# indistinguishable from one that works.
$removed = @()
foreach ($name in @('chunkconnector-server.toml', 'chunkconnector-synced.toml')) {
    $conf = Join-Path $RunDir "config\$name"
    # A THROW, NOT A SKIP. This guard used to be folded into the same `if` as the existence test,
    # where it could never fail and therefore protected nothing. If the path above is ever edited
    # into something that does not end in the name being deleted, that is a bug in this script and
    # it should stop, not quietly decline to clean up.
    if ((Split-Path $conf -Leaf) -ne $name) {
        throw "config reset is aimed at the wrong file: $conf"
    }
    if (Test-Path $conf) {
        Remove-Item $conf -Force
        $removed += $name
    }
}
if (@($removed).Count) { "  removed the previous run's config ($($removed -join ', '))" }
else { '  no previous config to remove' }
Send-Verb 'world ckc-loading flat 0' | Out-Null
"  world ready after $(Wait-ForWorld) ticks"
# THE `gamerule` VERB, NOT `cmd gamerule`, and this is the one command in these passes that gets
# its own verb. At 26.2 every gamerule stopped being a camelCase string key and became a
# namespaced registry entry, so `/gamerule doDaylightCycle false` answers "Incorrect argument for
# command" from 26.2 on. `cmd` reports that the command was SENT, not that it worked, so the pass
# ran with the daylight cycle still going and nothing said a word - the same silent-success shape
# as the simdistance default below. The harness verb takes the legacy name on any version and
# translates it where it has to, so one line is correct on all of them.
Send-Verb 'gamerule doDaylightCycle false' | Out-Null
Send-Verb 'cmd time set noon' | Out-Null
Send-Verb 'opt pauseonlostfocus false' | Out-Null
# BOTH DISTANCES PINNED LOW, so a region can be left behind in one short hop rather than a long
# walk. The preload margin is 4 by default, so the region wakes 8 chunks out and sleeps past that.
#
# RENDER DISTANCE IS THE ONE DOING THE WORK, which was measured rather than assumed and is not
# what this comment used to say. Simulation distance has a minimum of 5, and `OptionInstance.set`
# answers a refusal by falling back to THE OPTION'S DEFAULT - 12 - so `opt simdistance 4` set 12
# every time it was ever sent. The harness says so out loud now: `simdistance=12 (REFUSED 4)`.
#
# The pass was sound anyway, because a chunk cannot tick unless it is loaded and loading comes
# from view distance, so the ticking radius is min(simulation, view). Measured on NeoForge
# 21.10.63 with simulation distance sitting at 12, reading the row through the player:
#
#     renderdistance 4    ..LBEEEEEEEEEBL..    E reaches 4 chunks
#     renderdistance 12   EEEEEEEEEEEEEEEEE    E reaches at least 8, the grid's own limit
#     renderdistance 4    ..LBEEEEEEEEEBL..    back again, so it tracks the knob
#
# 5 rather than 4 below, because 5 is the lowest value the option will take and a verb that is
# refused teaches the next reader nothing. It changes no measurement here: with view distance at
# 4, min(5, 4) is still 4.
#
# THE CLIENT OPTIONS, NOT /dh. On an integrated server the client pushes its own view and
# simulation distance to the server, so a server-side setting is overwritten and the command
# reports success while changing nothing. The first run of this pass set /dh simdistance 4,
# believed it, and read a 17x17 grid of solid entity-ticking - the player's own loading, measured
# and mistaken for the region's border.
#
# AND THE REPLY IS CHECKED, because this same mistake happened twice - once at /dh above, once at
# the option's own minimum - and the second one went unnoticed for four versions. The harness now
# reports what the option actually holds and marks a refusal, so a version that moves this minimum
# again fails here instead of silently widening the test. Carried back from the branches that were
# already doing it: 1.21.11 and the three 26.x lines had this guard and not the reload scenario,
# this branch had the reload scenario and not the guard, and a copy either way would have deleted
# real work.
$sim = Send-Verb 'opt simdistance 5'
Check 'simulation distance was accepted, not silently defaulted' `
    ($sim -match 'simdistance=5' -and $sim -notmatch 'REFUSED') "reply: $sim"
Send-Verb 'opt renderdistance 4' | Out-Null
Send-Verb 'cmd give @s chunkconnector:chunk_linker' | Out-Null
# 20, not 3. `cmd` returns when the command is sent, not when its effect has reached the client's
# copy of the inventory - at 3 ticks `hold` reported holding air, and only the generous waits in
# the build loop afterwards saved the run from failing for no reason at all.
Send-Verb 'wait 20' | Out-Null
$held = Send-Verb 'hold 0'

Check 'the Connector is in hand before anything is linked' `
    ($held -match 'chunk_linker') "held: $held"

# Did the mod's own resources and data actually load?
#
# ADDED BECAUSE THE LOOP PASSED A BUILD THAT COULD NOT BE PLAYED. Found on the 1.21.3 branch and
# carried to every other one, since nothing about the hole is version specific. On 1.21.3 the recipe
# failed to parse for an entire climb without a single assertion noticing, because every pass
# here gives itself the Connector instead of crafting one. On 1.21.4 the item had no model at
# all and rendered as the magenta missing-texture cube, and the visual pass still passed: it
# only asks whether the frame CHANGED, and a missing-texture cube changes a frame perfectly well.
#
# Data and asset formats are versioned separately from the Java API, so they break on their own
# schedule and a compiler never sees them. Minecraft treats both as non-fatal: it logs the
# failure, drops the thing, and carries on. That makes the log the only place the truth is
# written down.
#
# How the pattern is drawn, and the one exclusion it carries, are written up at
# Get-ModComplaints, which reads the log here and again after the world is reopened.
$log = Join-Path $RunDir 'logs/latest.log'
$complaints = Get-ModComplaints $log
Check 'the mod loaded its own resources and data without complaint' `
    (@($complaints).Count -eq 0) ("first: " + ($complaints | Select-Object -First 1))

'--- building a six chunk line at (100,100)..(100,105) ------------'
#
# Six rather than three, and the player parks at one end. The border check further down needs a
# chunk that is past the region's far edge AND out of the player's own reach - with simulation
# distance pinned to 4, a three chunk region has no such chunk, and the "border" being measured
# would really be the player's own tickets.
#
# 40 ticks after each teleport before clicking. Four was not enough: a hundred chunks from spawn
# the ground has to generate before the crosshair can land on it, and a click into unloaded air
# links nothing and says nothing. The first run of this script built a one chunk region and the
# three assertions downstream all failed on the consequences rather than on anything real.
$length = 6
for ($dz = 0; $dz -lt $length; $dz++) {
    Send-Verb ("tp {0} -60 {1} 0 80" -f $homeX, ($homeZ + 16 * $dz)) -Quiet | Out-Null
    Send-Verb 'wait 40' -Quiet | Out-Null
    Send-Verb 'use' -Quiet | Out-Null
    Send-Verb 'wait 8' -Quiet | Out-Null
}
$lines = Get-Inspect
$counts = Region-Counts $lines
$built = if ($counts) { $counts.Chunks } else { 0 }
Check "region built with $length chunks" ($built -eq $length) "chunks=$built"

# The precondition every distance-based assertion below rests on, checked rather than assumed.
# A chunk six out from the player must not be entity-ticking on the player's account alone; if it
# is, simulation distance did not take and nothing after this means anything.
$probe = Get-Inspect 8
# Six chunks EAST of the player, and six east of the region's single column - so the only thing
# that could possibly be holding it up is the player.
$farFromPlayer = Grid-State $probe 106 (100 + $length - 1)
Check "the player's own reach is short enough to measure the region's" `
    ($farFromPlayer -ne 'E') `
    ("a chunk 6 out reads '" + $farFromPlayer + "' - the player is loading everything")

'--- 1. walked away: the whole region sleeps ----------------------'
Send-Verb ("tp {0} -60 {1} 0 0" -f $farX, $farZ) -Quiet | Out-Null
Send-Verb 'wait 140' | Out-Null
$lines = Get-Inspect
$counts = Region-Counts $lines
Check 'every member unloaded once nobody is near' `
    ($counts -and $counts.Unloaded -eq $counts.Chunks) `
    ("unloaded=" + $counts.Unloaded + " of " + $counts.Chunks)

'--- 2. came back: the whole region ticks -------------------------'
#
# Parked at the NEAR end of the line, chunk (100,100), so the far end is six chunks off - well past
# a simulation distance of 4. If the far chunks tick, it is the region holding them up and not the
# player, which is the entire claim being tested.
Send-Verb ("tp {0} -60 {1} 0 0" -f $homeX, $homeZ) -Quiet | Out-Null
Send-Verb 'wait 140' | Out-Null
$lines = Get-Inspect 8
$counts = Region-Counts $lines
Check 'every member entity-ticking, including those out of the player''s own range' `
    ($counts -and $counts.Entity -eq $counts.Chunks) `
    ("entity=" + $counts.Entity + " of " + $counts.Chunks)

'--- 3. the border a live region leaves ---------------------------'
#
# One chunk past the far end of the line, at (100,106). A live region drags its neighbours up to
# block ticking; that border is unavoidable and documented, and its absence would mean the region
# is not really held the way the mod claims.
#
# The first version of this check looked at a chunk two steps from where the player was standing,
# which simulation distance had already raised to entity ticking - it was measuring the player's
# own loading and calling it the region's border.
$borderState = Grid-State $lines 100 (100 + $length)
Check "the chunk past the region's far edge is block-ticking" `
    ($borderState -eq 'B') `
    ("got '" + $borderState + "', expected B")

'--- 4. regions disabled: nothing held, nothing lost --------------'
Send-Verb 'cmd ckc regions disable' | Out-Null
Send-Verb ("tp {0} -60 {1} 0 0" -f $farX, $farZ) -Quiet | Out-Null
Send-Verb 'wait 140' | Out-Null
$lines = Get-Inspect
$counts = Region-Counts $lines
Check 'nothing held while regions are disabled' `
    ($counts -and $counts.Unloaded -eq $counts.Chunks) `
    ("unloaded=" + $counts.Unloaded + " of " + $counts.Chunks)
Check 'the region itself survived being disabled' `
    ($counts -and $counts.Chunks -eq $built) `
    ("chunks=" + $counts.Chunks + ", was " + $built)
Send-Verb 'cmd ckc regions enable' | Out-Null
Send-Verb 'wait 20' | Out-Null

'--- 5. closed and reopened: the region is still there ------------'
#
# THE THING EVERY ASSERTION ABOVE TAKES FOR GRANTED. All four scenarios question a region inside
# the session that built it - a region that has only ever existed in memory. The mod's promise is
# longer than a session: chunks stay linked until somebody unlinks them.
#
# Nothing checked that until now, and the code it rests on is the kind that fails quietly.
# RegionStore is SavedData with a codec: the write goes through toList, the read through fromList
# and addRegion, and nothing in the first four scenarios exercises either. A codec that encodes
# the regions to nothing, or decodes them into a store whose chunk index is empty, leaves all 29
# assertions above green, because not one of them closes the world.
#
# Measured rather than assumed, with the store on disk tampered with between the close and the
# reopen: moved aside, the reopened world reports "no regions in this dimension"; filled with
# rubbish, it reports the same and the game logs `Error loading saved data:
# SavedDataType[chunkconnector_regions] ... Invalid tag id: 90`. So this scenario really does read
# what landed on disk, and nothing in the mod is holding the region across the close.
#
# WHAT IT STILL DOES NOT COVER, because one reload cannot: a mutation that forgets setDirty() on a
# store that was READ from disk rather than created. A new store is marked dirty by
# DimensionDataStorage.set the moment computeIfAbsent builds it, so the first session saves
# whatever it holds either way. Catching that needs a third session - open, edit, close, reopen -
# and this stops at the second.
#
# So close it, look on disk, open it again, and put the same questions to the region that comes
# back. Last on purpose: it is the only scenario here that cannot be undone.
# Where the log stands now, so the reload can be judged on what it adds rather than on
# everything the session has ever said.
$logMark = if (Test-Path $log) { @(Get-Content $log).Count } else { 0 }
Send-Verb 'leave' | Out-Null
Wait-ForTitle

# ON DISK, which is the assertion that distinguishes "saved" from "still in memory". Every other
# check in this section would also pass if the region had never left RAM - the integrated server
# is the same process, and a store that was never written but also never dropped looks identical
# from the inside. This one cannot be satisfied that way.
#
# TWO LAYOUTS, AND NEITHER MOVE WAS THE MOD'S DOING:
#
#   1.21.1 .. 1.21.11   <save>/data/chunkconnector_regions.dat
#   26.1 onward         <save>/dimensions/minecraft/overworld/data/chunkconnector/regions.dat
#
# 26.1 turned the SavedData id from a String into an Identifier, and the storage resolves it as
# `id.withSuffix(".dat").resolveAgainst(<dimension>/data)` - so the id became a directory plus a
# file name rather than a file name. Vanilla moved with it: chunk_tickets.dat is now
# data/minecraft/chunk_tickets.dat. The per-dimension folders were renamed in the same release,
# DIM-1 becoming dimensions/minecraft/the_nether.
#
# Both spellings are listed in full and the first that exists is used. Taken from listing the save
# trees of real runs on 1.21.1, 1.21.10 and 26.3, not from reading the API - this assertion
# hardcoded the first layout and reported the mod had saved nothing on all three 26.x branches,
# while the reload assertions below it passed on those same runs and proved it had.
$save = Join-Path $RunDir 'saves\ckc-loading'
$datCandidates = @(
    (Join-Path $save 'data\chunkconnector_regions.dat'),
    (Join-Path $save 'dimensions\minecraft\overworld\data\chunkconnector\regions.dat')
)
$dat = $datCandidates | Where-Object { Test-Path $_ } | Select-Object -First 1
Check 'the region was written to disk when the world closed' `
    ($null -ne $dat) ("none of these exist: " + ($datCandidates -join '  |  '))
if ($dat) { "  store on disk: $($dat.Substring($save.Length + 1))" }

# AND IT HAS A REGION IN IT, measured against a file guaranteed to be empty rather than against a
# number. The store is per dimension, and the same codec writes one for the nether during the same
# run - a dimension this pass never visits and never links anything in. So the overworld's copy
# must be the larger of the two. Measured while writing this: 146 bytes against 48 on NeoForge,
# 145/48 on Forge, 147/48 on Fabric, the few bytes of spread being the owner's name.
#
# A literal byte count would be a hostage to the codec and to every future field. This baseline is
# written by the same version of the same mod, in the same run, seconds apart.
#
# EXCEPT ON 1.21.1, WHICH WRITES NO SUCH SIBLING. 1.21.3 does, from identical registration and
# identical call sites in the mod - both reach every dimension through getAllLevels - so the
# difference is in the game's own handling of a store that was created and never modified, not in
# anything this mod does. Not chased further than that, because it is the baseline that is
# missing, not the region: 1.21.1 wrote the overworld's 146 bytes exactly like every other version.
#
# So when there is no sibling to calibrate against, fall back to the size an empty SavedData
# envelope actually has. 48 bytes, measured in three save trees rather than chosen: on 1.21.1
# (neoforge_data_attachments.dat, in all three dimensions), on 1.21.10 (this store's own nether
# copy, on all three loaders) and on 26.3 (its nether copy, and vanilla's chunk_tickets). The run
# says which of the two checks it used, because "passed" means a different thing in each.
$emptyCandidates = @(
    (Join-Path $save 'DIM-1\data\chunkconnector_regions.dat'),
    (Join-Path $save 'DIM1\data\chunkconnector_regions.dat'),
    (Join-Path $save 'dimensions\minecraft\the_nether\data\chunkconnector\regions.dat'),
    (Join-Path $save 'dimensions\minecraft\the_end\data\chunkconnector\regions.dat')
)
$datSize = if ($dat) { (Get-Item $dat).Length } else { 0 }
$empty = $emptyCandidates | Where-Object { Test-Path $_ } | Select-Object -First 1
if ($empty) {
    $emptySize = (Get-Item $empty).Length
    $sizeOk = ($emptySize -gt 0 -and $datSize -gt $emptySize)
    $sizeWhy = "overworld=$datSize bytes, an empty store from the same run=$emptySize bytes " +
        "($($empty.Substring($save.Length + 1)))"
} else {
    $emptySize = 48
    $sizeOk = ($datSize -gt $emptySize)
    $sizeWhy = "overworld=$datSize bytes, no sibling store in this save, so the measured " +
        "$emptySize-byte empty envelope was used instead"
}
"  empty-store baseline: $(if ($empty) { 'measured in this run' } else { 'the 48-byte envelope' })"
Check 'what landed on disk is a region and not an empty store' $sizeOk $sizeWhy

Send-Verb 'world ckc-loading flat 0' | Out-Null
# WRAPPED, because "the world will not open a second time" is the single most likely way this
# scenario fails, and it deserves a named assertion rather than a stack trace. The bug that
# prompted all of this - a null dataFixType on a SavedDataType - throws inside the world load
# itself: the save opens once and refuses forever after. A pass that died here with a PowerShell
# exception would still be caught by the gate, which only looks for the closing line, but whoever
# read the output would have to work out what happened.
$reopened = $true
try { "  world ready after $(Wait-ForWorld) ticks" }
catch { $reopened = $false; "  " + $_.Exception.Message }
Check 'the world opens a second time at all' `
    $reopened 'the client never got back into the world after reopening the save'

# Read from wherever the reopened world put the player, which is a hundred chunks from the region
# either way - the position it was left at, or world spawn. The region lines inspect prints cover
# every region in the dimension, not only those inside the grid, so this does not depend on which.
$lines = Get-Inspect
$total = Region-Total $lines
$counts = Region-Counts $lines
Check 'exactly one region came back - not none, and not two' `
    ($total -eq 1) "regions=$total"
Check "the reloaded region still has all $built chunks" `
    ($counts -and $counts.Chunks -eq $built) `
    ("chunks=" + $(if ($counts) { $counts.Chunks } else { 'no region at all' }))
Check 'the reloaded region is asleep while nobody is near it' `
    ($counts -and $counts.Unloaded -eq $counts.Chunks) `
    ("unloaded=" + $(if ($counts) { "$($counts.Unloaded) of $($counts.Chunks)" } else { "no region at all" }))

# Back to the near end of the line, and the same precondition as before the reload, re-checked
# rather than carried over. Simulation distance is a client option that survives in options.txt,
# but the server is told about it afresh on every join, and both claims below are about a chunk
# being held by the region rather than by the player.
Send-Verb ("tp {0} -60 {1} 0 0" -f $homeX, $homeZ) -Quiet | Out-Null
Send-Verb 'wait 140' | Out-Null
$lines = Get-Inspect 8
$counts = Region-Counts $lines
$farFromPlayer = Grid-State $lines 106 (100 + $length - 1)
Check "the player's reach is still short after the reload" `
    ($farFromPlayer -ne 'E') `
    ("a chunk 6 out reads '" + $farFromPlayer + "' - the player is loading everything")
Check 'the reloaded region holds its members up again' `
    ($counts -and $counts.Entity -eq $counts.Chunks) `
    ("entity=" + $(if ($counts) { "$($counts.Entity) of $($counts.Chunks)" } else { "no region at all" }))
# The far end of the line, five chunks out - past a simulation distance of 4, so nothing but the
# region can be holding it. A region that came back at the wrong coordinates, or came back as a
# set of chunks near the player, fails here while passing every count above.
$farMember = Grid-State $lines 100 (100 + $length - 1)
Check 'the reloaded region is at the same coordinates it was built at' `
    ($farMember -eq 'E') `
    ("the chunk at (100," + (100 + $length - 1) + ") reads '" + $farMember + "', expected E")

# AND THE LOG, read again from where it stood before the world closed. This is the assertion that
# catches the quiet version of the failure. Minecraft wraps the whole saved-data read in
# `catch (Exception)`, logs it, and hands back null - so a store that cannot be parsed does not
# crash the game, it comes back EMPTY. The counts above catch that too, but only when the loss is
# total; a fault that drops some members, or one in a dimension this pass never visits, leaves the
# counts looking right and the log saying otherwise.
$reloadComplaints = Get-ModComplaints $log $logMark
Check 'reopening the world logged nothing about this mod' `
    (@($reloadComplaints).Count -eq 0) ("first: " + ($reloadComplaints | Select-Object -First 1))


# --- THE REACH MODIFIER IS GRANTED FROM THE MAIN HAND ONLY ---
#
# BLOCK_INTERACTION_RANGE is an attribute of the PLAYER, not of the item that granted it, so a
# modifier declared for both hands gives the extended reach to whatever the OTHER hand holds. The
# mod shipped that way once: with the linker in the off hand, a pickaxe in the main hand placed
# and broke blocks at four times the normal range. Nothing here could see it, because no pass had
# ever read the attribute.
#
# Asserted as RATIOS, not as numbers. The bare range is 4.5 in survival but 5 in creative, where
# vanilla adds its own creative_mode_block_range modifier, and the dev client's world is creative:
# hardcoding 4.5 and 18 failed all three checks on a build whose reach was correct. What the mod
# promises is four times whatever the player already had, so that is what this measures.
#
# `item replace` rather than `give` plus a keypress: the slot `give` lands in has to be guessed,
# and swapping hands would depend on F still being bound in whatever options.txt the dev client
# happens to have written.
# The id changes in the middle of this range: 1.21 and 1.21.1 register the attribute as
# minecraft:player.block_interaction_range, 1.21.3 and later as the bare name. Resolved by ASKING
# rather than from the Minecraft version, so the next branch needs no edit here. A refused command
# comes back as an ERR reply, not an exception, which is what the probe tests.
#
# Both forms were read out of the versions' own jars, NOT from their lang files: 1.21.1 keys this
# attribute as attribute.name.generic.block_interaction_range while registering it under
# `player.`, so the lang file names a prefix that is the id on no version at all. The first
# attempt here trusted that key, and 1.21.1 refused both candidates and stopped the pass.
$script:ReachAttr = ''
function Get-ReachAttr {
    if ($script:ReachAttr -ne '') { return $script:ReachAttr }
    foreach ($id in @('minecraft:block_interaction_range',
                     'minecraft:player.block_interaction_range')) {
        $probe = Send-Verb ('cmd attribute @s ' + $id + ' get') -Quiet
        if ($probe -notlike 'ERR *') { $script:ReachAttr = $id; return $id }
    }
    throw 'no block interaction range attribute id answered'
}

function Get-Reach {
    $reply = Send-Verb ('cmd attribute @s ' + (Get-ReachAttr) + ' get') -Quiet
    if ($reply -match '([0-9]+(?:[.,][0-9]+)?)[^0-9]*$') {
        return [double](($Matches[1]) -replace ',', '.')
    }
    return -1
}

Send-Verb 'cmd item replace entity @s weapon.mainhand with minecraft:air' -Quiet | Out-Null
Send-Verb 'cmd item replace entity @s weapon.offhand with minecraft:air' -Quiet | Out-Null
$bareReach = Get-Reach
Check 'the attribute reads back with empty hands' ($bareReach -gt 0) "got $bareReach"

Send-Verb 'cmd item replace entity @s weapon.mainhand with chunkconnector:chunk_linker' -Quiet | Out-Null
$mainReach = Get-Reach
Check 'the linker in the main hand quadruples reach' `
    ([math]::Abs($mainReach - 4 * $bareReach) -lt 0.001) "bare $bareReach, main $mainReach"

Send-Verb 'cmd item replace entity @s weapon.mainhand with minecraft:diamond_pickaxe' -Quiet | Out-Null
Send-Verb 'cmd item replace entity @s weapon.offhand with chunkconnector:chunk_linker' -Quiet | Out-Null
$offReach = Get-Reach
Check 'the linker in the off hand leaves the main hand at the bare reach' `
    ([math]::Abs($offReach - $bareReach) -lt 0.001) "bare $bareReach, off $offReach"

''
if ($script:Failures -eq 0) { 'ALL ASSERTIONS PASSED' } else { ("FAILURES: " + $script:Failures) }
$client.Close()

# THE LAST THING THIS PASS DOES, so a runner can tell a finished run from one that died partway.
# PASS and FAIL counts cannot make that distinction: a pass that dies after four checks reads from
# outside as a green four-check run, and one did - strict mode stopped this script at an unguarded
# .Count and the runner reported "OK ... green" over two checks of the twenty it contains.
'PASS-COMPLETE'
