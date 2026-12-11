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
# TWO FRAMES OF THE SAME RUN, never a blessed image. The camera is parked, the frame is taken,
# the world is changed, the frame is taken again from the identical position. Nothing to bless,
# nothing to re-bless, and it means the same thing on every Minecraft version. See frames.ps1.
#
# BUT "THE FRAME CHANGED" IS NOT EVIDENCE, and for most of this project it was the only thing
# asserted. Those assertions ask whether two frames DIFFER, not whether the mod drew anything,
# and the two come apart completely. Run against a Forge build whose region curtain was being
# culled out of the frame graph - drawing literally nothing in the level - this pass reported
# ALL VISUAL ASSERTIONS PASSED and its own single.png was bare grass. A parked camera differs
# from itself by 2.6% to 22.2% of pixels depending on the run, so a 1% bar was clearing itself.
#
# What decides it is the mod's own COLOUR: see Measure-ColourGain in frames.ps1. The curtain is
# drawn at hsvToRgb(hue, 0.85, 1.0) and nothing in a superflat noon scene is that saturated, so
# asking whether a block of one vivid hue is on screen separates the two builds absolutely -
# hundreds to thousands of pixels when it draws, exactly zero in every scenario when it does
# not. The frame-difference checks are kept and relabelled as the smoke tests they are: they
# still catch a frozen client, a camera that never moved, and a capture that silently failed.
#
# The assertion world is SUPERFLAT, deliberately: a uniform ground height makes the fixed camera
# exact and the frames maximally comparable. The appearance world is generated terrain at a fixed
# seed, because that is the shape of world players are in, and because a flat world once hid a real
# rendering bug here for an entire session.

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
. (Join-Path $PSScriptRoot 'frames.ps1')

$shots = Join-Path $RunDir 'screenshots'
$script:Failures = 0

# THE COLOUR BAR: how much of one hue has to be on screen before the curtain counts as drawn,
# as a fraction of the sampled pixels. Set from measurement, not taste. Measured on Forge
# 60.1.18 at 854x480, superflat, noon, saturation gate 0.6, over two runs - the exact counts
# move between runs because a region's colour comes from its UUID and is different every time:
#
#                                  curtain drawn        curtain culled
#     the empty scene                      0 px               0 px
#     1. one linked chunk          1851-2144 px              0 px
#     2. extended to a neighbour   1981-2336 px              0 px
#     3. a line of three             326-412 px              0 px   <- the weakest
#     4. unlinked from the middle  1485-2310 px              0 px
#
# The right-hand column is a real build of this mod whose frame pass was being culled out of the
# frame graph, so it drew nothing whatever in the level. It reads exactly zero everywhere, in
# every scenario, in both runs. That is the separation this bar sits in: 0.1% is 77 sampled
# pixels, four to five times under the weakest curtain and above a column of zeroes.
#
# For contrast, on that same culled build the "did the frame change" metric reported between
# 2.6% and 21.8% of pixels moved, every reading clearing its own 1% bar. It is kept below as a
# smoke test and is not evidence that anything was drawn.
$script:ColourBar = 0.001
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


# WAIT FOR THE WORLD, do not guess at how long it takes.
#
# The same lesson the terrain landing below already learned, applied one step earlier. These were
# fixed waits - 160 ticks for the flat world, 220 for the generated one - and a fixed wait is a
# guess about a machine. Opening a world that already exists on disk is slower than creating an
# empty one, generated terrain is slower than superflat, and a busy machine is slower than an
# idle one. When the guess ran short the very next verb got `ERR no player - not in a world` and
# the whole pass died at the point where it was about to photograph the thing it exists to
# photograph.
#
# Polling turns the guess into a condition. The player appearing in `status` is the world being
# ready, by definition, and it is what every verb afterwards actually depends on.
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
# A scenario: park, photograph, change the world, park again, photograph, assert on the pair.
#
# TWO ASSERTIONS, and only the second one is evidence.
#
# "Changed the frame" is a smoke test. It catches a client that froze, a camera that never moved,
# a capture that silently failed - and it cannot tell a drawn curtain from a restless one.
# Measured against a build drawing nothing whatever in the level it still reported between 2.6%
# and 22.2% of pixels moved, every reading clearing the 1% bar it was judged against, and the
# floor check at startup measures the same thing fresh every run.
#
# "Put its colour on the screen" is the real one, and it comes in two forms because the changes
# here are of two kinds. See Measure-ColourGain in frames.ps1 for the measurements behind both.
#
#   MinColourPresent  the best hue bin of the AFTER frame. The default, and the right question
#                     for the curtain: these scenarios add and remove at once, so the curtain can
#                     be plainly on screen while the delta is flat or negative.
#   MinColourGain     the delta between the frames. Only for a change that purely ADDS, like the
#                     chunk map arriving in a corner, where the before frame already holds a
#                     curtain that would satisfy presence on its own. Zero disables it.
function Scenario {
    param(
        [string] $Name,
        [string] $Title,
        [string] $Note,
        [double] $CentreX,
        [double] $CentreZ,
        [scriptblock] $Change,
        [double] $MinFraction = 0.01,
        [double] $MinColourPresent = $script:ColourBar,
        [double] $MinColourGain = 0.0
    )
    "--- $Title"
    Park-Fixed $CentreX $CentreZ
    $before = Capture ($Name + '-before')
    & $Change
    Park-Fixed $CentreX $CentreZ
    $after = Capture $Name

    $diff = Compare-Frames -Before $before -After $after
    $pct = [math]::Round($diff.Fraction * 100, 2)
    $okDiff = Check "$Name changed the frame (smoke test only)" `
        ($diff.Fraction -ge $MinFraction) "only $pct% of pixels moved"

    $c = Measure-ColourGain -Before $before -After $after
    $presentPct = [math]::Round($c.PresentFraction * 100, 3)
    $gainPct = [math]::Round($c.Fraction * 100, 3)

    $okColour = $true
    $verdict = "$pct% of the frame changed"
    if ($MinColourPresent -gt 0) {
        $okColour = (Check "$Name put its colour on the screen" `
            ($c.PresentFraction -ge $MinColourPresent) `
            "best hue bin holds $($c.Present) sampled px ($presentPct%), empty scene holds $script:FloorText") -and $okColour
        $verdict += "; $presentPct% of sampled pixels sit at $($c.PresentHue)deg"
    }
    if ($MinColourGain -gt 0) {
        $okColour = (Check "$Name added its colour to the screen" `
            ($c.Fraction -ge $MinColourGain) `
            "best hue bin gained $($c.Gain) sampled px ($gainPct%), empty scene holds $script:FloorText") -and $okColour
        $verdict += "; $gainPct% arrived at $($c.BestHue)deg"
    }

    $script:Rows += @{
        Title = $Title
        Note = $Note
        Passed = ($okDiff -and $okColour)
        Verdict = $verdict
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
"  world ready after $(Wait-ForWorld) ticks"
# The `gamerule` verb, not `cmd gamerule`: from 26.2 a gamerule is a namespaced registry entry
# rather than a camelCase key, so the command form fails there while `cmd` still reports success.
# It matters more here than anywhere else - a running daylight cycle changes the light between two
# photographs. See loading-pass.ps1 for the whole story.
Send-Verb 'gamerule doDaylightCycle false' | Out-Null
Send-Verb 'cmd time set noon' | Out-Null
Send-Verb 'opt pauseonlostfocus false' | Out-Null
Send-Verb 'cmd weather clear' | Out-Null
Send-Verb 'opt bobview false' | Out-Null
Send-Verb 'cmd give @s chunkconnector:chunk_linker' | Out-Null
Send-Verb 'wait 20' | Out-Null
$held = Send-Verb 'hold 0'
Check 'the Connector is in hand' ($held -match 'chunk_linker') "held: $held" | Out-Null


# THE EMPTY SCENE, measured rather than assumed.
#
# Two captures of the same parked camera with NOTHING changed in between, taken before anything
# is linked. This fixes both numbers the assertions below lean on:
#
#   the noise floor     how much of the frame moves when nothing happened. Whatever differs here
#                       is the camera, the renderer and the machine - terrain re-rendering,
#                       sub-pixel settling, dithering - and it is what "the frame changed" is
#                       really being measured against. Across runs here it has read anywhere
#                       from 2.6% to 22.2%, which is how that assertion cleared its own 1% bar
#                       every time on a mod that was drawing nothing.
#   the colour floor    how much vivid colour this scene holds with no curtain in it. Superflat
#                       at noon, with the saturation gate at 0.6, it holds NONE - nothing in
#                       the scenery is vivid enough to count. That is what makes "is its colour
#                       on screen" a fair question to ask at all.
#
# Both are asserted, in the one direction that matters: the colour floor must sit well under the
# bar the scenarios use. If a future renderer, biome or resource pack makes this scene vivid
# enough to approach it, the assertions below stop meaning what they claim - and this should
# fail and say so rather than quietly passing everything downstream.
$c0 = Chunk-Centre 0 0
Park-Fixed $c0.X $c0.Z
$floorA = Capture 'floor-a'
Send-Verb 'wait 20' -Quiet | Out-Null
Park-Fixed $c0.X $c0.Z
$floorB = Capture 'floor-b'

$floorDiff = Compare-Frames -Before $floorA -After $floorB
$floorCol = Measure-ColourGain -Before $floorA -After $floorB
$floorDiffPct = [math]::Round($floorDiff.Fraction * 100, 2)
$floorColPct = [math]::Round($floorCol.PresentFraction * 100, 3)
$script:FloorText = "$floorColPct% ($($floorCol.Present) px)"
"  empty scene: nothing changed, yet $floorDiffPct% of pixels moved; its best hue bin holds $script:FloorText"

Check 'the empty scene is clear of the colour bar the scenarios use' `
    ($floorCol.PresentFraction -lt ($script:ColourBar / 3.0)) `
    "floor $floorColPct% is not comfortably under $([math]::Round($script:ColourBar * 100, 3))%" | Out-Null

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

# A LOWER COLOUR BAR HERE, and for a reason rather than to make it pass. Everything above is the
# curtain, drawn across the world; this is a HUD panel a couple of hundred pixels square whose
# region fills are deliberately dimmed, so it puts far less of any one hue on screen - 144
# sampled pixels, against 412 for the weakest curtain. It is still a colour assertion and still
# separates cleanly from a floor of exactly zero; it just cannot be held to the curtain's
# number, so it is asked for a gain of 0.05% where the curtain is asked for 0.1% present.
Scenario -Name 'map' -Title '5. The chunk map' `
    -Note 'The overlay appears in the corner. Fills say what a chunk belongs to, dots what it is doing.' `
    -CentreX $c0.X -CentreZ ($c0.Z + 16) -Change { Send-Verb 'cmd ckc map on 4' -Quiet | Out-Null } `
    -MinFraction 0.002 -MinColourPresent 0 -MinColourGain 0.0005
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
"  world ready after $(Wait-ForWorld) ticks"
Send-Verb 'gamerule doDaylightCycle false' | Out-Null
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
Send-Verb 'gamerule fallDamage false' -Quiet | Out-Null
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

# THE LAST THING THIS PASS DOES, so a runner can tell a finished run from one that died partway.
# PASS and FAIL counts cannot make that distinction: a pass that dies after four checks reads from
# outside as a green four-check run, and one did - strict mode stopped this script at an unguarded
# .Count and the runner reported "OK ... green" over two checks of the twenty it contains.
'PASS-COMPLETE'
