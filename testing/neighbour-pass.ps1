# Can one region half-wake another?
#
# A region's promise is that its chunks tick together. The loading pass checks that for a region on
# its own; this checks it for a region with a NEIGHBOUR, which is where it was broken.
#
# THE MECHANISM. Ticket levels propagate. An ACTIVE member sits at level 31, and ChunkTracker
# spreads a level to all eight neighbours at level+1 and outward, so one chunk out is 32
# (BLOCK_TICKING - block entities there DO tick) and two out is 33 (loaded, inert). Propagation
# does not stop at a region boundary. If an active region's bleed lands on a DORMANT region's
# members, those members tick while the rest of their own region stays frozen - this mod's own
# promise broken inside a region someone linked specifically to stop exactly that.
#
# A player can never cause this: their disc reaches simulationDistance + 2 and a region wakes at
# simulationDistance + PRELOAD_MARGIN, which is further. So proximity to a player was a complete
# answer for players and no answer at all for regions, and the gap went unnoticed until someone
# built two regions near each other and looked at the chunk map.
#
# WHAT IS ASSERTED, and why it is the invariant rather than the wake decision. "Region B should be
# awake when A is" is a statement about one geometry and one margin; change PRELOAD_MARGIN and the
# test is measuring something else. The promise is simpler and does not move: EVERY REGION HAS ALL
# OF ITS CHUNKS IN THE SAME STATE. All unloaded, all inert, or all ticking - never a mixture. So
# that is what is checked, at a sweep of player positions across the margin boundary.
#
# Usage:  neighbour-pass.ps1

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

function Get-Inspect {
    param([int] $Radius = 8)
    Send-Verb 'chat clear' -Quiet | Out-Null
    Send-Verb ("cmd ckc inspect " + $Radius) -Quiet | Out-Null
    Send-Verb 'wait 4' -Quiet | Out-Null
    $reply = Send-Verb 'chat 40' -Quiet
    $body = $reply -replace '^OK ', ''
    return ($body -split '\\n') | Where-Object { $_ -match '\[ckc\]' }
}

# Every region line, parsed. Index-free: which region is "1" depends on map iteration order, and
# this pass cares about all of them equally.
function All-Regions {
    param([string[]] $Lines)
    $out = @()
    foreach ($line in ($Lines | Where-Object { $_ -match 'region \d+/' })) {
        $m = [regex]::Match($line, 'chunks=(\d+) unloaded=(\d+) loaded=(\d+) block=(\d+) entity=(\d+)')
        if ($m.Success) {
            $out += @{
                Chunks   = [int] $m.Groups[1].Value
                Unloaded = [int] $m.Groups[2].Value
                Loaded   = [int] $m.Groups[3].Value
                Block    = [int] $m.Groups[4].Value
                Entity   = [int] $m.Groups[5].Value
            }
        }
    }
    return $out
}

# The invariant. One bucket must hold every chunk the region has.
function Describe {
    param($R)
    return ("chunks=" + $R.Chunks + " unloaded=" + $R.Unloaded + " loaded=" + $R.Loaded +
            " block=" + $R.Block + " entity=" + $R.Entity)
}
function Is-Coherent {
    param($R)
    $max = [Math]::Max([Math]::Max($R.Unloaded, $R.Loaded), [Math]::Max($R.Block, $R.Entity))
    return ($max -eq $R.Chunks)
}

# ---------------------------------------------------------------- setup

Send-Verb 'leave' | Out-Null
$title = $false
for ($i = 0; $i -lt 150 -and -not $title; $i++) {
    Start-Sleep -Milliseconds 700
    $s = Send-Verb 'status' -Quiet
    if ($s -match 'level=none' -and $s -match 'overlay=none') { $title = $true }
}
if (-not $title) { throw 'client never came back to the title screen after leave' }
'  back at the title screen'

# Only ever this script's own world, by exact name, and only with no world loaded.
$save = Join-Path $RunDir 'saves\ckc-neighbour'
if ((Test-Path $save) -and (Split-Path $save -Leaf) -eq 'ckc-neighbour') {
    Remove-Item $save -Recurse -Force
    '  removed the previous run''s world'
} else {
    '  no previous world to remove'
}

Send-Verb 'world ckc-neighbour flat 0' | Out-Null
Send-Verb 'wait 160' | Out-Null
# The `gamerule` verb, not `cmd gamerule`: from 26.2 a gamerule is a namespaced registry entry
# rather than a camelCase key, so the command form fails there while `cmd` still reports success.
# This pass was the one that got missed when the other three were converted on 26.2 and 26.3, and
# it had been running with the daylight cycle still going. See loading-pass.ps1.
Send-Verb 'gamerule doDaylightCycle false' | Out-Null
Send-Verb 'cmd time set noon' | Out-Null
Send-Verb 'opt pauseonlostfocus false' | Out-Null
# Pinned low, so margin = 4 + PRELOAD_MARGIN(4) = 8 chunks and the whole test fits in a short hop.
Send-Verb 'opt simdistance 4' | Out-Null
Send-Verb 'opt renderdistance 4' | Out-Null
Send-Verb 'cmd give @s chunkconnector:chunk_linker' | Out-Null
Send-Verb 'wait 20' | Out-Null
$held = Send-Verb 'hold 0'
Check 'the Connector is in hand before anything is linked' `
    ($held -match 'chunk_linker') "held: $held"

# ------------------------------------------------- two regions, not one
#
# A at chunks (100,107),(100,108).  B at chunks (101,109),(101,110).
#
# B IS DIAGONAL TO A ON PURPOSE. Linking merges across ORTHOGONAL neighbours only, so a diagonal
# touch leaves two regions whose members are one chunk apart - inside the two-chunk bleed. Put them
# orthogonally adjacent and they become a single region, and this pass would assert nothing at all.
'--- building A at (100,107..108) and B at (101,109..110) ----------'
foreach ($z in 1720, 1736) {
    Send-Verb ("tp 1608 -60 {0} 0 80" -f $z) -Quiet | Out-Null
    Send-Verb 'wait 40' -Quiet | Out-Null
    Send-Verb 'use' -Quiet | Out-Null
    Send-Verb 'wait 8' -Quiet | Out-Null
}
foreach ($z in 1752, 1768) {
    Send-Verb ("tp 1624 -60 {0} 0 80" -f $z) -Quiet | Out-Null
    Send-Verb 'wait 40' -Quiet | Out-Null
    Send-Verb 'use' -Quiet | Out-Null
    Send-Verb 'wait 8' -Quiet | Out-Null
}

Send-Verb 'tp 1608 -60 1608 0 0' -Quiet | Out-Null
Send-Verb 'wait 160' -Quiet | Out-Null
$regions = All-Regions (Get-Inspect)
Check 'the diagonal touch left TWO regions, not one merged one' `
    (@($regions).Count -eq 2) ("regions=" + @($regions).Count)
Check 'each has its two chunks' `
    (@($regions | Where-Object { $_.Chunks -eq 2 }).Count -eq 2) `
    (($regions | ForEach-Object { $_.Chunks }) -join ',')

# ------------------------------------------------------- the invariant
#
# A sweep across the margin boundary rather than one position. Parked at chunk (100,100) the
# distances are: A 7 and 8 (inside the margin of 8), B 9 and 10 (outside it). That one-chunk gap is
# the whole bug - A is awake, B is not, and B's near member is one chunk from A's far member.
#
# 200 ticks of settling, not 140. A region that has just been woken spends time in WARMING with its
# chunks arriving one at a time, and a region read mid-warm is legitimately mixed. The invariant is
# about the settled state; reading too early would fail it for the wrong reason.
'--- the invariant, swept across the margin boundary --------------'
$stops = @(
    @{ Z = 1288; Label = 'chunk  80 - far from both' },
    @{ Z = 1528; Label = 'chunk  95 - approaching' },
    @{ Z = 1576; Label = 'chunk  98 - A nearly in reach' },
    @{ Z = 1608; Label = 'chunk 100 - A inside the margin, B outside' },
    @{ Z = 1656; Label = 'chunk 103 - both inside the margin' },
    @{ Z = 1768; Label = 'chunk 110 - standing in B' }
)
foreach ($stop in $stops) {
    Send-Verb ("tp 1608 -60 {0} 0 0" -f $stop.Z) -Quiet | Out-Null
    Send-Verb 'wait 200' -Quiet | Out-Null
    $regions = All-Regions (Get-Inspect)
    if (@($regions).Count -ne 2) {
        Check ("two regions still present at " + $stop.Label) $false ("regions=" + @($regions).Count)
        continue
    }
    $bad = $regions | Where-Object { -not (Is-Coherent $_) }
    Check ("no region is split across tick levels at " + $stop.Label) `
        (@($bad).Count -eq 0) `
        (($bad | ForEach-Object { Describe $_ }) -join ' | ')
}

# The other half of the promise: the closure must not pin regions awake forever. If waking a
# neighbour had no matching release, everything within a chain of regions would stay loaded for the
# rest of the session and every assertion above would still pass.
'--- and they do still all sleep ----------------------------------'
Send-Verb 'tp 1608 -60 1288 0 0' -Quiet | Out-Null
Send-Verb 'wait 200' -Quiet | Out-Null
$regions = All-Regions (Get-Inspect)
$awake = $regions | Where-Object { $_.Unloaded -ne $_.Chunks }
Check 'both regions are fully unloaded once nobody is near either' `
    (@($regions).Count -eq 2 -and @($awake).Count -eq 0) `
    (($regions | ForEach-Object { Describe $_ }) -join ' | ')

''
if ($script:Failures -eq 0) { 'ALL NEIGHBOUR ASSERTIONS PASSED' } else { ("FAILURES: " + $script:Failures) }
$client.Close()

# THE LAST THING THIS PASS DOES, so a runner can tell a finished run from one that died partway.
# PASS and FAIL counts cannot make that distinction: a pass that dies after four checks reads from
# outside as a green four-check run, and one did - strict mode stopped this script at an unguarded
# .Count and the runner reported "OK ... green" over two checks of the twenty it contains.
'PASS-COMPLETE'
