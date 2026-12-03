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
    [string] $RunDir = (Join-Path $PSScriptRoot '../run'),
    [string] $HarnessHost = '127.0.0.1',
    [int]    $Port = 25800
)

$ErrorActionPreference = 'Stop'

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

# Waited for, not guessed at. `leave` schedules the disconnect and answers immediately, and the
# disconnect itself saves the world and halts the integrated server - which takes however long it
# takes. A fixed `wait` here deleted the save folder mid-save on the first attempt and wedged the
# client thread hard enough that it had to be killed from outside.
#
# `wait` is no good for this either: it runs on the client thread, which is the thread doing the
# shutting down. Wall-clock polling of `status` is the only honest way to know the world has gone.
$title = $false
for ($i = 0; $i -lt 150 -and -not $title; $i++) {
    Start-Sleep -Milliseconds 700
    $s = Send-Verb 'status' -Quiet
    if ($s -match 'level=none' -and $s -match 'overlay=none') { $title = $true }
}
if (-not $title) { throw 'client never came back to the title screen after leave' }
'  back at the title screen'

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
$conf = Join-Path $RunDir 'config\chunkconnector-synced.toml'
if ((Split-Path $conf -Leaf) -ne 'chunkconnector-synced.toml') {
    throw "config reset is aimed at the wrong file: $conf"
}
if (Test-Path $conf) {
    Remove-Item $conf -Force
    '  removed the previous run''s config'
} else {
    # Say so. This file was chunkconnector-server.toml until 26.3 renamed ModConfig.Type SERVER
    # to SYNCED, and the step went on matching nothing without a word. A cleanup that cannot
    # report doing nothing is indistinguishable from one that works.
    '  no previous config to remove'
}
Send-Verb 'world ckc-loading flat 0' | Out-Null
Send-Verb 'wait 160' | Out-Null
Send-Verb 'gamerule doDaylightCycle false' | Out-Null
Send-Verb 'cmd time set noon' | Out-Null
Send-Verb 'opt pauseonlostfocus false' | Out-Null
# Pinned low so a region can be left behind in one short hop rather than a long walk. The preload
# margin is 4 by default, so the region wakes 8 chunks out and sleeps past that.
#
# The CLIENT options, not /dh. On an integrated server the client pushes its own view and simulation
# distance to the server, so a server-side setting is overwritten and the command reports success
# while changing nothing. The first run of this pass set /dh simdistance 4, believed it, and read a
# 17x17 grid of solid entity-ticking - the player's own loading, measured and mistaken for the
# region's border.
#
# FIVE, NOT FOUR, AND THE REPLY IS CHECKED - because the same mistake happened a second time, one
# layer further down, and went unnoticed for four versions.
#
# Minecraft's simulation distance has a minimum of 5. `OptionInstance.set` does not clamp an
# illegal value; it logs one ERROR line and falls back to THE OPTION'S DEFAULT, which is 12. So
# `opt simdistance 4` was setting simulation distance to 12 on every run of this pass, on every
# version, while the harness - which echoed the requested value - answered `OK simdistance=4`.
#
# The pass still measured correctly, by luck rather than design: render distance 4 bounds what can
# be loaded at all, so nothing 6 chunks out could tick whatever simulation distance said. The
# guard below is what would have caught it had the luck gone the other way, and it is why the
# results from those runs still stand.
#
# The harness now reports what the option actually holds and marks a refusal, so a future version
# moving this floor again fails here instead of silently widening the test.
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
# ADDED BECAUSE THE LOOP PASSED A BUILD THAT COULD NOT BE PLAYED. On 1.21.3 the crafting recipe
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
# Deliberately broad - any ERROR or WARN naming this mod. A narrower pattern would have to
# predict the next format change's wording, which is precisely what cannot be predicted.
$log = Join-Path $RunDir 'logs/latest.log'
$complaints = @()
if (Test-Path $log) {
    $complaints = Select-String -Path $log -Pattern '(ERROR|WARN).*chunkconnector' |
        Where-Object { $_.Line -notmatch 'Chunk Connector 0' } |
        ForEach-Object { ($_.Line -replace '^\[[^\]]*\]\s*', '') } |
        Select-Object -Unique
}
Check 'the mod loaded its own resources and data without complaint' `
    ($complaints.Count -eq 0) ("first: " + ($complaints | Select-Object -First 1))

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
Check 'simulation distance is actually low' `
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

''
if ($script:Failures -eq 0) { 'ALL ASSERTIONS PASSED' } else { ("FAILURES: " + $script:Failures) }
$client.Close()
