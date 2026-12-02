# A scripted pass over the things this mod draws, with a photograph of each.
#
# Drives a running dev client through the Dev Harness socket. Nothing here touches the mouse: the
# client links, merges, splits and photographs on its own, so the same run can be repeated exactly
# and compared against the last one.
#
# TWO CAMERA STYLES, on purpose.
#
#   Fixed    a consistent overhead three-quarter view, framing the whole region the same way every
#            time. Comparable between runs and between versions, which is what an assertion needs.
#   Eye      standing on the ground where a player would stand. Useless for diffing - the subject
#            moves around the frame - but it is the only view that answers whether the thing looks
#            right, which a top-down frame cannot.
#
# The assertion world is SUPERFLAT, deliberately: a uniform ground height makes the fixed camera
# exact and the frames maximally comparable. The appearance world is generated terrain at a fixed
# seed, because that is the shape of world players are in, and because a flat world once hid a real
# rendering bug here for an entire session.
#
# Usage:  visual-pass.ps1 [-RunDir <path to the dev client's run folder>]

param(
    [string] $RunDir = (Join-Path $PSScriptRoot '..\run'),
    [string] $HarnessHost = '127.0.0.1',
    [int]    $Port = 25800
)

$ErrorActionPreference = 'Stop'

# ---------------------------------------------------------------- transport

$script:Client = $null
$script:Reader = $null
$script:Writer = $null

function Connect-Harness {
    $script:Client = New-Object System.Net.Sockets.TcpClient
    $script:Client.Connect($HarnessHost, $Port)
    $stream = $script:Client.GetStream()
    $stream.ReadTimeout = 120000
    $script:Writer = New-Object System.IO.StreamWriter($stream, (New-Object System.Text.UTF8Encoding $false))
    $script:Writer.AutoFlush = $true
    $script:Reader = New-Object System.IO.StreamReader($stream, [System.Text.Encoding]::UTF8)
}

function Send-Verb {
    param([string] $Verb, [switch] $Quiet)
    $script:Writer.WriteLine($Verb)
    $reply = $script:Reader.ReadLine()
    if (-not $Quiet) { "  {0,-38} {1}" -f $Verb, $reply }
    if ($reply -like 'ERR *') { throw "harness refused '$Verb': $reply" }
    return $reply
}

# ---------------------------------------------------------------- geometry
#
# A chunk's centre block, and the camera positions that frame it. Everything is derived from chunk
# coordinates so a scenario is described by the chunks it uses and nothing else.

$Ground = -60.0          # superflat surface; the player stands here
$FixedHeight = 26.0      # how far above the ground the fixed camera sits
$FixedBack = 26.0        # how far south of the subject it sits
$FixedPitch = 42.0       # looking down by this much
$EyeBack = 22.0

function Chunk-Centre {
    param([int] $Cx, [int] $Cz)
    return @{ X = $Cx * 16 + 8.5; Z = $Cz * 16 + 8.5 }
}

function Stand-In-Chunk {
    param([int] $Cx, [int] $Cz)
    $c = Chunk-Centre $Cx $Cz
    # Pitch 80 puts the crosshair on the ground a step ahead - inside this chunk, well clear of any
    # border, so the click always lands where the scenario says it does.
    Send-Verb ("tp {0} {1} {2} 0 80" -f $c.X, $Ground, $c.Z) -Quiet | Out-Null
    Send-Verb 'wait 3' -Quiet | Out-Null
}

function Capture-Fixed {
    param([double] $CentreX, [double] $CentreZ, [string] $Name)
    Send-Verb ("tp {0} {1} {2} 180 {3}" -f $CentreX, ($Ground + $FixedHeight), ($CentreZ + $FixedBack), $FixedPitch) -Quiet | Out-Null
    Send-Verb 'clean' -Quiet | Out-Null
    Send-Verb 'wait 6' -Quiet | Out-Null
    Send-Verb ("shot fixed-" + $Name)
}

function Capture-Eye {
    param([double] $CentreX, [double] $CentreZ, [string] $Name, [double] $EyeGround = $Ground)
    Send-Verb ("tp {0} {1} {2} 180 0" -f $CentreX, $EyeGround, ($CentreZ + $EyeBack)) -Quiet | Out-Null
    Send-Verb 'clean' -Quiet | Out-Null
    Send-Verb 'wait 6' -Quiet | Out-Null
    Send-Verb ("shot eye-" + $Name)
}

function Link-Chunk {
    param([int] $Cx, [int] $Cz)
    Stand-In-Chunk $Cx $Cz
    Send-Verb 'use' -Quiet | Out-Null
    Send-Verb 'wait 6' -Quiet | Out-Null
}

function Unlink-Chunk {
    param([int] $Cx, [int] $Cz)
    Stand-In-Chunk $Cx $Cz
    Send-Verb 'attack' -Quiet | Out-Null
    Send-Verb 'wait 6' -Quiet | Out-Null
}

# ---------------------------------------------------------------- the pass

$assertWorld = 'ckc-visual-pass'
$lookWorld = 'ckc-visual-look'

# A fresh world every run, or scenario 1 inherits whatever the last run linked. Only ever the two
# worlds this script owns, by exact name, inside the dev client's own run folder.
foreach ($w in @($assertWorld, $lookWorld)) {
    $save = Join-Path $RunDir ('saves\' + $w)
    if ((Test-Path $save) -and (Split-Path $save -Leaf) -eq $w) {
        Remove-Item $save -Recurse -Force
        "removed stale world $w"
    }
}

Connect-Harness
'--- setup -------------------------------------------------------'
Send-Verb 'ping'
Send-Verb 'window 854 480'
Send-Verb ('world ' + $assertWorld + ' flat 0')
Send-Verb 'wait 160' | Out-Null
Send-Verb 'cmd gamerule doDaylightCycle false'
Send-Verb 'cmd time set noon'
Send-Verb 'cmd weather clear'
Send-Verb 'opt bobview false'
Send-Verb 'cmd give @s chunkconnector:chunk_linker'
Send-Verb 'wait 3' | Out-Null
Send-Verb 'hold 0'

'--- 1. one linked chunk -----------------------------------------'
Link-Chunk 0 0
$c = Chunk-Centre 0 0
Capture-Fixed $c.X $c.Z 'single'
Capture-Eye $c.X $c.Z 'single'

'--- 2. extended to a neighbour (merge) --------------------------'
Link-Chunk 0 1
Capture-Fixed $c.X ($c.Z + 16) 'merged'

'--- 3. a line of three ------------------------------------------'
Link-Chunk 0 2
Capture-Fixed $c.X ($c.Z + 16) 'line'

'--- 4. unlinked from the middle (split) -------------------------'
Unlink-Chunk 0 1
Capture-Fixed $c.X ($c.Z + 16) 'split'
Capture-Eye $c.X ($c.Z + 16) 'split'

'--- 5. the chunk map --------------------------------------------'
Send-Verb 'cmd ckc map on 4'
Capture-Fixed $c.X ($c.Z + 16) 'map'
Send-Verb 'cmd ckc map off'

'--- 6. appearance, on real terrain ------------------------------'
#
# A generated world at a fixed seed. The camera here is eye level, and the ground height is not
# known in advance, so the player is dropped from above and left to land before anything is framed.
Send-Verb 'leave'
Send-Verb 'wait 20' | Out-Null
Send-Verb ('world ' + $lookWorld + ' normal 12345')
Send-Verb 'wait 200' | Out-Null
Send-Verb 'cmd gamerule doDaylightCycle false'
Send-Verb 'cmd time set noon'
Send-Verb 'cmd weather clear'
Send-Verb 'cmd give @s chunkconnector:chunk_linker'
Send-Verb 'wait 3' | Out-Null
Send-Verb 'hold 0'

# Wherever the spawn put us. Link the chunk underfoot, then back off along +Z and let gravity settle
# the camera onto whatever the ground turns out to be.
$status = Send-Verb 'status' -Quiet
$here = [regex]::Match($status, 'x=(-?[\d.]+) y=(-?[\d.]+) z=(-?[\d.]+)')
$px = [double] $here.Groups[1].Value
$pz = [double] $here.Groups[3].Value
"  spawn at x=$px z=$pz"

Send-Verb ("look 0 80") -Quiet | Out-Null
Send-Verb 'wait 2' -Quiet | Out-Null
Send-Verb 'use' -Quiet | Out-Null
Send-Verb 'wait 6' -Quiet | Out-Null

Send-Verb ("tp {0} 200 {1} 180 0" -f $px, ($pz + $EyeBack)) -Quiet | Out-Null
Send-Verb 'wait 120' -Quiet | Out-Null
Send-Verb 'clean' -Quiet | Out-Null
Send-Verb 'wait 6' -Quiet | Out-Null
Send-Verb 'shot eye-terrain'

$script:Client.Close()
''
'Screenshots are in ' + (Join-Path $RunDir 'screenshots')
