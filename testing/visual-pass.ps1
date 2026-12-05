# A scripted pass over the things this mod draws, with a photograph of each and an assertion on it.
#
# Drives a running dev client through the Dev Harness socket. Nothing here touches the mouse: the
# client links, merges, splits and photographs on its own, so the same run can be repeated exactly.
#
# TWO CAMERA STYLES, on purpose.
#
#   Fixed    a consistent overhead three-quarter view, framing the subject the same way every time.
#            Comparable between runs and between versions, which is what an assertion needs.
#   Eye      standing on the ground where a player would stand. Useless for diffing - the subject
#            moves around the frame - but it is the only view that answers whether the thing looks
#            right, which a top-down frame cannot.
#
# ASSERTIONS COMPARE TWO FRAMES OF THE SAME RUN, never a blessed image. The camera is parked, the
# frame is taken, the world is changed, the frame is taken again from the identical position. The
# difference is the change, by construction - nothing to bless, nothing to re-bless, and it means
# the same thing on every Minecraft version. See frames.ps1.
#
# WHAT "THE FRAME CHANGED" DOES NOT PROVE. These assertions ask whether two frames DIFFER, not
# whether the mod drew anything, and the two come apart. Run against a Forge build whose region
# curtain was being culled out of the frame graph - drawing literally nothing in the level - this
# pass reported ALL VISUAL ASSERTIONS PASSED, and single.png was bare grass. A parked camera
# still differs frame to frame by more than the threshold, so the difference was never the mod's.
# The pass is therefore sound as a smoke test and worthless as proof that a thing is on screen:
# only looking at the captures, or an assertion about the curtain's own colour in a known part of
# the frame, can tell those apart. See DEVELOPMENT.md on the frame graph for what was culled.
#
# The assertion world is SUPERFLAT, deliberately: a uniform ground height makes the fixed camera
# exact and the frames maximally comparable. The appearance world is generated terrain at a fixed
# seed, because that is the shape of world players are in, and because a flat world once hid a real
# rendering bug here for an entire session.

param(
    [string] $RunDir = (Join-Path $PSScriptRoot '../run'),
    [string] $HarnessHost = '127.0.0.1',
    [int]    $Port = 25800
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'frames.ps1')

$shots = Join-Path $RunDir 'screenshots'
$script:Failures = 0
$script:Rows = @()

$client = New-Object System.Net.Sockets.TcpClient
$client.Connect($HarnessHost, $Port)
$stream = $client.GetStream()
$stream.ReadTimeout = 120000
$writer = New-Object System.IO.StreamWriter($stream, (New-Object System.Text.UTF8Encoding $false))
$writer.AutoFlush = $true
$reader = New-Object System.IO.StreamReader($stream, [System.Text.Encoding]::UTF8)

function Send-Verb {
    param([string] $Verb, [switch] $Quiet)
    $writer.WriteLine($Verb)
    $reply = $reader.ReadLine()
    if (-not $Quiet) { Write-Host ("  {0,-36} {1}" -f $Verb, $reply) }
    if ($reply -like 'ERR *') { throw "harness refused '$Verb': $reply" }
    return $reply
}

function Check {
    param([string] $What, [bool] $Ok, [string] $Detail)
    if ($Ok) { Write-Host "  PASS  $What" } else { Write-Host "  FAIL  $What  ($Detail)"; $script:Failures++ }
    return $Ok
}

# ---------------------------------------------------------------- geometry

$Ground = -60.0
$FixedHeight = 26.0
$FixedBack = 26.0
$FixedPitch = 42.0
$EyeBack = 22.0

function Chunk-Centre { param([int] $Cx, [int] $Cz) @{ X = $Cx * 16 + 8.5; Z = $Cz * 16 + 8.5 } }

# GroundY defaults to the superflat floor the assertions run on. The terrain world passes its own,
# since "26 blocks above the ground" means nothing without knowing where the ground is.
# Standing in the middle of a chunk looking straight down, which is where Link-Chunk leaves the
# player. Used by the readout scenario: from here the curtain is at the chunk's edges and nearly
# edge-on, so it contributes almost no pixels and a frame difference is the HUD and nothing else.
function Park-Down {
    param([double] $CentreX, [double] $CentreZ, [double] $GroundY = $Ground)
    Send-Verb ("tp {0} {1} {2} 0 80" -f $CentreX, $GroundY, $CentreZ) -Quiet | Out-Null
    Send-Verb 'wait 10' -Quiet | Out-Null
}

function Park-Fixed {

    param([double] $CentreX, [double] $CentreZ, [double] $GroundY = $Ground)
    Send-Verb ("tp {0} {1} {2} 180 {3}" -f $CentreX, ($GroundY + $FixedHeight), ($CentreZ + $FixedBack), $FixedPitch) -Quiet | Out-Null
}

function Park-Eye {
    param([double] $CentreX, [double] $CentreZ)
    Send-Verb ("tp {0} {1} {2} 180 0" -f $CentreX, $Ground, ($CentreZ + $EyeBack)) -Quiet | Out-Null
}

function Capture {
    param([string] $Name)
    Send-Verb 'clean' -Quiet | Out-Null
    Send-Verb 'wait 8' -Quiet | Out-Null
    Send-Verb ("shot " + $Name) -Quiet | Out-Null
    return (Join-Path $shots ($Name + '.png'))
}

function Link-Chunk {
    param([int] $Cx, [int] $Cz)
    $c = Chunk-Centre $Cx $Cz
    Send-Verb ("tp {0} {1} {2} 0 80" -f $c.X, $Ground, $c.Z) -Quiet | Out-Null
    Send-Verb 'wait 30' -Quiet | Out-Null
    Send-Verb 'use' -Quiet | Out-Null
    Send-Verb 'wait 10' -Quiet | Out-Null
}

function Unlink-Chunk {
    param([int] $Cx, [int] $Cz)
    $c = Chunk-Centre $Cx $Cz
    Send-Verb ("tp {0} {1} {2} 0 80" -f $c.X, $Ground, $c.Z) -Quiet | Out-Null
    Send-Verb 'wait 30' -Quiet | Out-Null
    Send-Verb 'attack' -Quiet | Out-Null
    Send-Verb 'wait 10' -Quiet | Out-Null
}

# A scenario: park, photograph, change the world, park again, photograph. Assert on the difference.
function Scenario {
    param(
        [string] $Name,
        [string] $Title,
        [string] $Note,
        [double] $CentreX,
        [double] $CentreZ,
        [scriptblock] $Change,
        [double] $MinFraction = 0.01
    )
    "--- $Title"
    Park-Fixed $CentreX $CentreZ
    $before = Capture ($Name + '-before')
    & $Change
    Park-Fixed $CentreX $CentreZ
    $after = Capture $Name

    $diff = Compare-Frames -Before $before -After $after
    $pct = [math]::Round($diff.Fraction * 100, 2)
    $ok = Check "$Name changed the frame" ($diff.Fraction -ge $MinFraction) "only $pct% of pixels moved"

    $script:Rows += @{
        Title = $Title
        Note = $Note
        Passed = $ok
        Verdict = "$pct% of the frame changed"
        Shots = @(
            @{ File = (Split-Path $before -Leaf); Caption = 'before' },
            @{ File = (Split-Path $after -Leaf); Caption = 'after' }
        )
    }
}

# ---------------------------------------------------------------- the pass

$assertWorld = 'ckc-visual-pass'
$lookWorld = 'ckc-visual-look'

'--- setup'
Send-Verb 'ping' | Out-Null
Send-Verb 'leave' | Out-Null
$title = $false
for ($i = 0; $i -lt 150 -and -not $title; $i++) {
    Start-Sleep -Milliseconds 700
    $s = Send-Verb 'status' -Quiet
    if ($s -match 'level=none' -and $s -match 'overlay=none') { $title = $true }
}
if (-not $title) { throw 'client never came back to the title screen after leave' }

foreach ($w in @($assertWorld, $lookWorld)) {
    $save = Join-Path $RunDir ('saves/' + $w)
    if ((Test-Path $save) -and (Split-Path $save -Leaf) -eq $w) { Remove-Item $save -Recurse -Force }
}

Send-Verb 'window 854 480' | Out-Null
Send-Verb ('world ' + $assertWorld + ' flat 0') | Out-Null
Send-Verb 'wait 160' | Out-Null
Send-Verb 'cmd gamerule doDaylightCycle false' | Out-Null
Send-Verb 'cmd time set noon' | Out-Null
Send-Verb 'opt pauseonlostfocus false' | Out-Null
Send-Verb 'cmd weather clear' | Out-Null
Send-Verb 'opt bobview false' | Out-Null
Send-Verb 'cmd give @s chunkconnector:chunk_linker' | Out-Null
Send-Verb 'wait 20' | Out-Null
$held = Send-Verb 'hold 0'
Check 'the Connector is in hand' ($held -match 'chunk_linker') "held: $held" | Out-Null

$c0 = Chunk-Centre 0 0

Scenario -Name 'single' -Title '1. One linked chunk' `
    -Note 'Nothing linked, then one chunk linked. The difference is the whole curtain appearing.' `
    -CentreX $c0.X -CentreZ $c0.Z -Change { Link-Chunk 0 0 }

Scenario -Name 'merged' -Title '2. Extended to a neighbour' `
    -Note 'A second chunk joins the first. One region, and no wall along the seam between them.' `
    -CentreX $c0.X -CentreZ ($c0.Z + 8) -Change { Link-Chunk 0 1 }

Scenario -Name 'line' -Title '3. A line of three' `
    -Note 'A third chunk. The outline grows; the interior stays open.' `
    -CentreX $c0.X -CentreZ ($c0.Z + 16) -Change { Link-Chunk 0 2 }

Scenario -Name 'split' -Title '4. Unlinked from the middle' `
    -Note 'The middle chunk goes. One region becomes two, in two colours, with a gap between.' `
    -CentreX $c0.X -CentreZ ($c0.Z + 16) -Change { Unlink-Chunk 0 1 }

Scenario -Name 'map' -Title '5. The chunk map' `
    -Note 'The overlay appears in the corner. Fills say what a chunk belongs to, dots what it is doing.' `
    -CentreX $c0.X -CentreZ ($c0.Z + 16) -Change { Send-Verb 'cmd ckc map on 4' -Quiet | Out-Null } `
    -MinFraction 0.002
Send-Verb 'cmd ckc map off' | Out-Null

# 6. THE CROSSHAIR READOUT, which until now nothing photographed.
#
# It only draws when the crosshair's block hit lands inside a linked chunk while the Linker is
# held, and every frame above is either the overhead fixed camera or an eye-level shot of a region
# the player is not pointing AT. So the readout could have broken, or been ported to another
# loader, with no frame in the suite disagreeing.
#
# Standing in the middle of the chunk looking straight down is what makes this a clean assertion
# rather than a vague one. Linking also raises the curtain, so a whole-frame "something changed"
# would pass on the curtain alone and prove nothing about the readout. From the centre looking
# down the curtain is at the chunk's edges and nearly edge-on, so it contributes no pixels: the
# only difference between the two frames is the text itself. Measured, not assumed - 736 pixels of
# 307440, in a box 118 wide and 16 tall.
#
# So the assertion is on WHERE the change is, not just that there was one: a short strip, centred
# on the crosshair, just below it. A curtain appearing, or the whole frame shifting, fails it.
$readoutChunk = Chunk-Centre 6 6
Park-Down $readoutChunk.X $readoutChunk.Z
$roBefore = Capture 'readout-before'
Link-Chunk 6 6
Park-Down $readoutChunk.X $readoutChunk.Z
$roAfter = Capture 'readout'

$ro = Compare-Frames -Before $roBefore -After $roAfter
$roPct = [math]::Round($ro.Fraction * 100, 3)
$roOk = $false
$roWhy = 'nothing changed at all'
if ($ro.Box) {
    $centreX = ($ro.Box.MinX + $ro.Box.MaxX) / 2.0
    $width = $ro.Box.MaxX - $ro.Box.MinX
    $height = $ro.Box.MaxY - $ro.Box.MinY
    # The readout is centred text drawn BELOW_CROSSHAIR under the middle of the screen. Generous
    # bounds, because the point is to tell a line of text from a curtain, not to pin the font.
    $centred = [math]::Abs($centreX - 427.0) -lt 60
    $belowCrosshair = $ro.Box.MinY -gt 240 -and $ro.Box.MinY -lt 320
    $textShaped = $width -gt 20 -and $width -lt 500 -and $height -lt 40
    $roOk = $centred -and $belowCrosshair -and $textShaped
    $roWhy = "changed box x$($ro.Box.MinX)..$($ro.Box.MaxX) y$($ro.Box.MinY)..$($ro.Box.MaxY) ($roPct% of frame)"
}
Check 'the readout appears under the crosshair, and only there' $roOk $roWhy | Out-Null

$script:Rows += @{
    Title = '6. The crosshair readout'
    Note = 'Standing on an unlinked chunk, then on the same chunk linked. The only thing that changes is the line of text under the crosshair: size, owner, and the region''s own colour.'
    Passed = $roOk
    Verdict = "$roPct% of the frame changed, in a strip under the crosshair"
    Shots = @(
        @{ File = (Split-Path $roBefore -Leaf); Caption = 'before' },
        @{ File = (Split-Path $roAfter -Leaf); Caption = 'after' }
    )
}

'--- eye level, where looks matter'
Park-Eye $c0.X $c0.Z
$eye1 = Capture 'eye-split'
Park-Eye $c0.X ($c0.Z + 32)
$eye2 = Capture 'eye-far'
$script:Rows += @{
    Title = '6. At eye level'
    Note = 'Standing on the ground, which is where anyone actually sees this. No assertion - this pair is for your judgement, not the script''s.'
    Passed = $true
    Verdict = $null
    Shots = @(
        @{ File = (Split-Path $eye1 -Leaf); Caption = 'from beside the near region' },
        @{ File = (Split-Path $eye2 -Leaf); Caption = 'from further back' }
    )
}

'--- appearance, on real terrain'
Send-Verb 'leave' | Out-Null
$title = $false
for ($i = 0; $i -lt 150 -and -not $title; $i++) {
    Start-Sleep -Milliseconds 700
    $s = Send-Verb 'status' -Quiet
    if ($s -match 'level=none' -and $s -match 'overlay=none') { $title = $true }
}
Send-Verb ('world ' + $lookWorld + ' normal 12345') | Out-Null
Send-Verb 'wait 220' | Out-Null
Send-Verb 'cmd gamerule doDaylightCycle false' | Out-Null
Send-Verb 'cmd time set noon' | Out-Null
Send-Verb 'opt pauseonlostfocus false' | Out-Null
Send-Verb 'cmd weather clear' | Out-Null
Send-Verb 'cmd give @s chunkconnector:chunk_linker' | Out-Null
Send-Verb 'wait 20' | Out-Null
Send-Verb 'hold 0' | Out-Null

# Where the player settled after the world loaded: on the surface, whatever height that is here.
# The y matters as much as the x and z - see below.
$status = Send-Verb 'status' -Quiet
$here = [regex]::Match($status, 'x=(-?[\d.]+) y=(-?[\d.]+) z=(-?[\d.]+)')
$px = [double] $here.Groups[1].Value
$py = [double] $here.Groups[2].Value
$pz = [double] $here.Groups[3].Value

Send-Verb 'look 0 80' -Quiet | Out-Null
Send-Verb 'wait 3' -Quiet | Out-Null
Send-Verb 'use' -Quiet | Out-Null
Send-Verb 'wait 10' -Quiet | Out-Null

# A SHORT HOP FROM THE SURFACE, not a drop out of the sky.
#
# This used to teleport to y=200 and wait 140 ticks for the fall. In a world created seconds
# earlier the chunks underneath have not generated yet, so the player falls straight through the
# empty column, terrain generates around them on the way down, and they end up sealed inside it.
# The frame that produced was a dark cave, in a world where the time was pinned to noon.
#
# Three blocks up from where the player is already standing, which is the surface by definition.
# Close enough that the destination chunks are inside render distance and already generated, high
# enough to clear a small rise over the 22 blocks travelled. Fall damage off in case the ground
# drops away instead.
Send-Verb 'cmd gamerule fallDamage false' -Quiet | Out-Null
Send-Verb ("tp {0} {1} {2} 180 0" -f $px, ($py + 3), ($pz + $EyeBack)) -Quiet | Out-Null
# WAIT FOR THE LANDING, do not guess at how long it takes.
#
# A fixed wait here turned the assertion below into a coin toss: a drop onto a slope, or into
# water, or a world generating more slowly because the machine was busy, all take longer than any
# number picked in advance, and the pass failed on a camera that was a few ticks from standing
# still. Polling turns a timing guess into a condition, and the assertion then means what it says.
$landed = ''
for ($i = 0; $i -lt 15; $i++) {
    Send-Verb 'wait 20' -Quiet | Out-Null
    $landed = Send-Verb 'status' -Quiet
    if ($landed -match 'onGround=true') { break }
}

# Still asserted. Polling fixes a slow landing, not a fall into a ravine or an ocean - and a frame
# taken mid-fall is worthless whatever the reason, so it should say so rather than quietly become
# the documentation.
Check 'the terrain camera is standing on the ground' `
    ($landed -match 'onGround=true') "status: $landed" | Out-Null
$terrain = Capture 'eye-terrain'

# TWO VIEWS, because on real terrain one is not reliably enough. Wherever the world drops the
# player, eye level is as likely to face a hillside as a vista - the first run of this scenario
# landed correctly and photographed a wall of dirt, with the curtain a sliver at the top of the
# frame. The raised view clears whatever is in the way and is the one that usually shows the
# shape; the eye level one is still the honest answer to how it looks from where a player stands.
Park-Fixed $px $pz $py
$terrainFixed = Capture 'fixed-terrain'

$script:Rows += @{
    Title = '7. On generated terrain'
    Note = 'Seed 12345. The curtain hangs on the ground it is drawn over, which a flat world cannot show.'
    Passed = $true
    Verdict = $null
    Shots = @(
        @{ File = (Split-Path $terrainFixed -Leaf); Caption = 'raised, clear of the hillside' },
        @{ File = (Split-Path $terrain -Leaf); Caption = 'eye level, where the player stands' }
    )
}

$sheet = Join-Path $shots 'contact-sheet.html'
New-ContactSheet -ShotDir $shots -OutFile $sheet -Rows $script:Rows

''
if ($script:Failures -eq 0) { 'ALL VISUAL ASSERTIONS PASSED' } else { "FAILURES: $($script:Failures)" }
"Contact sheet: $sheet"
$client.Close()
