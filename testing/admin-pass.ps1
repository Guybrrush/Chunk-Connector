# Does the admin panel's teleport and delete actually do anything?
#
# The other two passes never touch it. loading-pass asks what the mod DOES to chunks, visual-pass
# photographs what it DRAWS, and both get the Connector by giving it to themselves. Nothing in
# either presses a button, so for the whole of the climb so far `AdminService.teleport` and
# `AdminService.delete` had never run once in a test - including right after the teleport call was
# rewritten for 1.21.3, where the only evidence it was correct was having read vanilla's source.
#
# WHAT MAKES THIS DIFFERENT FROM THE OTHER PASSES. Every assertion here depends on a click landing
# where this script believes it did, and a click that misses is silent: the screen simply does not
# handle it, the state never changes, and the assertion that fails is three steps downstream of
# the actual mistake. So:
#
#   - every click asserts `handled=true` from the harness, which is Screen.mouseClicked's own
#     answer about whether anything took it;
#   - one click is aimed at empty panel space and asserts `handled=false`, because a `handled`
#     that is always true would make every other check here hollow;
#   - the coordinates are COMPUTED from the panel's layout rules and the live GUI scale, not
#     pasted in as numbers from a screenshot taken once.
#
# Usage:  admin-pass.ps1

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

$ErrorActionPreference = 'Stop'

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
    param([int] $Radius = 2)
    Send-Verb 'chat clear' -Quiet | Out-Null
    Send-Verb ("cmd ckc inspect " + $Radius) -Quiet | Out-Null
    Send-Verb 'wait 6' -Quiet | Out-Null
    $reply = Send-Verb 'chat 40' -Quiet
    $body = $reply -replace '^OK ', ''
    return ($body -split '\\n') | Where-Object { $_ -match '\[ckc\]' }
}

function Region-Count {
    param([string[]] $Lines)
    $line = $Lines | Where-Object { $_ -match 'region 1/' } | Select-Object -First 1
    if (-not $line) { return 0 }
    $m = [regex]::Match($line, 'chunks=(\d+)')
    if (-not $m.Success) { return 0 }
    return [int] $m.Groups[1].Value
}

# ------------------------------------------------- the panel's layout, mirrored
#
# These are AdminPanelScreen's own rules, restated. Mirroring them is the price of driving a
# screen that hand-draws its rows: they are hit-tested in mouseClicked rather than being widgets,
# so there is nothing to ask for their bounds. If the panel is relaid out, the `handled` checks
# below fail at the click rather than silently clicking the wrong thing.
#
# GUI UNITS, NOT PIXELS. A screen is laid out in the window divided by the GUI scale, and every
# number here is in those units. The harness takes the same units and echoes the pixel equivalent
# so a mix-up shows up in the log.

$ROW_HEIGHT = 20
$TOP = 38
$BOTTOM_MARGIN = 36

function Gui-Size {
    $s = Send-Verb 'status' -Quiet
    if ($s -notmatch 'window=(\d+)x(\d+)') { throw "status gave no window size: $s" }
    $winW = [int] $Matches[1]
    $winH = [int] $Matches[2]
    if ($s -notmatch 'guiScale=([\d.]+)') { throw "status gave no gui scale: $s" }
    $scale = [double] $Matches[1]
    # Minecraft rounds the scaled size UP, so a window that does not divide evenly still covers
    # its last row of pixels. Matching that matters at odd window sizes and nowhere else.
    return @{
        W     = [int] [math]::Ceiling($winW / $scale)
        H     = [int] [math]::Ceiling($winH / $scale)
        Scale = $scale
    }
}

function Panel-Left   { param($g) return [math]::Max(20, [math]::Floor($g.W / 2) - 180) }
function Panel-Right  { param($g) return [math]::Min($g.W - 20, [math]::Floor($g.W / 2) + 180) }
function Row-Y        { param($i) return $TOP + $i * $ROW_HEIGHT }

# Click targets, each the middle of the box AdminPanelScreen hit-tests.
#
# THESE TARGETS ASSUME THE LIST HAS NEVER BEEN SCROLLED, and nothing the panel says reveals
# whether it has.
#
# AdminPanelScreen draws row i at `listTop + i * ROW_HEIGHT - scroll`. Row-Y omits that last
# term, so every point below is the row's position at scroll 0. True for every pass so far,
# because none of them sends a scroll and the mod clamps scroll to 0 whenever the rows fit. It
# is an assumption all the same, and an unstated one is what this project keeps paying for: a
# target computed from stale rules does not fail where it is wrong. It clicks somewhere
# harmless and answers handled=false, which reads as a dead panel rather than a bad target.
#
# That is not hypothetical here. A literal mouse-button number in AdminPanelScreen went wrong
# at 26.3 and presented exactly that way - handled=false on every row - and the pass could not
# see it, because the instrument restated the same constant the mod did. The lesson is the
# reason for this block: anything mirrored from the mod has to say so and check what it can.
#
# WHAT CAN BE CHECKED FROM HERE is the half that bites first and bites silently: whether the
# point is inside the list viewport at all. The mod's hovering() refuses anything outside
# listTop .. height - BOTTOM_MARGIN, so a row past the bottom answers handled=false however
# right the rest of the arithmetic is. At the 854x480 dev window and guiScale 2 the viewport is
# 166 GUI units and holds 8 rows; a pass that grew past that would start reporting a dead panel.
#
# WHAT CANNOT is the scroll itself. So it is a contract: a pass that ever needs to scroll must
# stop using these functions rather than quietly drift away from what the panel draws.
function Assert-Row-Visible {
    param($g, $i)
    $y = (Row-Y $i) + 9
    $bottom = $g.H - $BOTTOM_MARGIN
    if ($y -lt $TOP -or $y -gt $bottom) {
        throw ("admin-pass.ps1: row $i would be clicked at y=$y, outside the list viewport " +
               "$TOP..$bottom (window is $($g.H) GUI units tall). AdminPanelScreen.hovering() " +
               "rejects that, so the click would answer handled=false and look like a dead " +
               "panel. Either the window is too small for this many rows, or the list has been " +
               "scrolled - these targets are the unscrolled positions.")
    }
}

# The inner brackets are not decoration: PowerShell binds the comma TIGHTER than +, so
# `@(a + 40, b + 9)` means `a + (40, b) + 9` and quietly builds a two-element array of the wrong
# thing. Spelt out, it fails at the arithmetic instead.
function Row-Point {
    param($g, $i)
    Assert-Row-Visible $g $i
    return @((((Panel-Left $g) + 40)),  (((Row-Y $i) + 9)))
}

function Go-Point {
    param($g, $i)
    Assert-Row-Visible $g $i
    return @((((Panel-Right $g) - 92)), (((Row-Y $i) + 9)))
}

function Delete-Point {
    param($g, $i)
    Assert-Row-Visible $g $i
    return @((((Panel-Right $g) - 37)), (((Row-Y $i) + 9)))
}

function Click-At {
    param($Point, [string] $What, [bool] $ExpectHandled = $true)
    $reply = Send-Verb ("mouse {0} {1}" -f $Point[0], $Point[1]) -Quiet
    $handled = [bool] ($reply -match 'handled=True')
    # Written to the host, not returned. Check emits its PASS or FAIL line onto the output stream,
    # and anything a function leaves on that stream is part of its return value - so without this
    # the caller's `$reply` is an array of [the pass line, the reply], the PASS lines vanish into
    # whatever the caller does with it, and the next -match quietly operates on the wrong thing.
    Check $What ($handled -eq $ExpectHandled) "reply: $reply" | Write-Host
    return $reply
}

# ---------------------------------------------------------------- setup

'--- setup -------------------------------------------------------'
Send-Verb 'ping' | Out-Null
Send-Verb 'leave' | Out-Null

$title = $false
for ($i = 0; $i -lt 150 -and -not $title; $i++) {
    Start-Sleep -Milliseconds 700
    $s = Send-Verb 'status' -Quiet
    if ($s -match 'level=none' -and $s -match 'overlay=none') { $title = $true }
}
if (-not $title) { throw 'client never came back to the title screen after leave' }
'  back at the title screen'

# Only ever this script's own world, by exact name, and only with the world closed.
$save = Join-Path $RunDir 'saves\ckc-admin'
if ((Test-Path $save) -and (Split-Path $save -Leaf) -eq 'ckc-admin') {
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
# chunkconnector-server.toml through 26.2, chunkconnector-synced.toml from 26.3. Both are named
# in full rather than found by a glob - a glob in a config directory is how a cleanup step ends
# up deleting somebody else's file - and it reports when it removed nothing, because a cleanup
# that cannot say so is indistinguishable from one that works.
$removed = @()
foreach ($name in @('chunkconnector-server.toml', 'chunkconnector-synced.toml')) {
    $conf = Join-Path $RunDir "config\$name"
    # A throw, not a skip: folded into the existence test this could never fail, so it protected
    # nothing. A path edited into something that does not end in the name being deleted is a bug
    # in this script, and it should stop rather than quietly decline to clean up.
    if ((Split-Path $conf -Leaf) -ne $name) {
        throw "config reset is aimed at the wrong file: $conf"
    }
    if (Test-Path $conf) {
        Remove-Item $conf -Force
        $removed += $name
    }
}
if ($removed.Count) { "  removed the previous run's config ($($removed -join ', '))" }
else { '  no previous config to remove' }

# A known window, because every coordinate below is derived from it.
Send-Verb 'window 854 480' | Out-Null
Send-Verb 'world ckc-admin flat 0' | Out-Null
Send-Verb 'wait 160' | Out-Null
# The `gamerule` verb, not `cmd gamerule`: from 26.2 a gamerule is a namespaced registry entry
# rather than a camelCase key, so the command form fails there while `cmd` still reports success.
# See loading-pass.ps1 for the whole story.
Send-Verb 'gamerule doDaylightCycle false' | Out-Null
Send-Verb 'opt pauseonlostfocus false' | Out-Null
Send-Verb 'cmd give @s chunkconnector:chunk_linker' | Out-Null
Send-Verb 'wait 20' | Out-Null
Send-Verb 'hold 0' | Out-Null

# Two chunks, (100,100) and (101,100), well away from world spawn. The anchor the panel teleports
# to is the lowest-sorting member, which is (100,100) - block 1608.5 at its middle.
$anchorX = 100 * 16 + 8.5
$anchorZ = 100 * 16 + 8.5
$awayX = 101 * 16 + 8.5

'--- a two chunk region to act on --------------------------------'
Send-Verb ("tp {0} -59 {1} 0 90" -f $anchorX, $anchorZ) -Quiet | Out-Null
Send-Verb 'wait 20' -Quiet | Out-Null
Send-Verb 'use' -Quiet | Out-Null
Send-Verb 'wait 10' -Quiet | Out-Null
Send-Verb ("tp {0} -59 {1} 0 90" -f $awayX, $anchorZ) -Quiet | Out-Null
Send-Verb 'wait 20' -Quiet | Out-Null
Send-Verb 'use' -Quiet | Out-Null
Send-Verb 'wait 20' -Quiet | Out-Null

$built = Region-Count (Get-Inspect)
Check 'a two chunk region exists to act on' ($built -eq 2) "chunks=$built"

$gui = Gui-Size
("  gui space is {0}x{1} at scale {2}" -f $gui.W, $gui.H, $gui.Scale)

# ---------------------------------------------------------------- 1. teleport

'--- 1. the Go button teleports to the region anchor --------------'
Send-Verb 'cmd ckc admin_panel' | Out-Null
Send-Verb 'wait 20' -Quiet | Out-Null
$s = Send-Verb 'status' -Quiet
Check 'the panel opened' ($s -match 'screen=AdminPanelScreen') "status: $s"

# The first level lists owners; clicking one drills into their regions.
Click-At (Row-Point $gui 0) 'clicking the owner row is taken by the panel' | Out-Null
Send-Verb 'wait 5' -Quiet | Out-Null

# THE SELF-CHECK. Empty space below the only row: AdminPanelScreen matches no row and answers
# false. Without this, `handled=true` everywhere else would prove nothing.
Click-At (Row-Point $gui 3) 'a click on empty panel space is NOT taken' $false | Out-Null

$before = Send-Verb 'status' -Quiet
$reply = Click-At (Go-Point $gui 0) 'clicking Go is taken by the panel'
Check 'Go closes the panel' ($reply -match 'now=none') "reply: $reply"
Send-Verb 'wait 20' -Quiet | Out-Null

$after = Send-Verb 'status' -Quiet
$mx = [regex]::Match($after, 'x=(-?[\d.]+)')
$mz = [regex]::Match($after, 'z=(-?[\d.]+)')
$landedX = if ($mx.Success) { [double] $mx.Groups[1].Value } else { -99999 }
$landedZ = if ($mz.Success) { [double] $mz.Groups[1].Value } else { -99999 }
# The whole point of the 1.21.3 port: teleportTo now takes a set of axes to treat as RELATIVE,
# and passing a non-empty one would land the player at anchor PLUS where they already were.
# Asserting the absolute destination is what catches that.
Check 'Go put the player on the region anchor, absolutely' `
    ([math]::Abs($landedX - $anchorX) -lt 0.001 -and [math]::Abs($landedZ - $anchorZ) -lt 0.001) `
    ("landed at $landedX,$landedZ, wanted $anchorX,$anchorZ; was " + $before)

# ---------------------------------------------------------------- 2. delete

'--- 2. Delete asks once, then deletes ----------------------------'
Send-Verb 'cmd ckc admin_panel' | Out-Null
Send-Verb 'wait 20' -Quiet | Out-Null
Click-At (Row-Point $gui 0) 'the owner row opens again' | Out-Null
Send-Verb 'wait 5' -Quiet | Out-Null

Click-At (Delete-Point $gui 0) 'the first Delete click is taken' | Out-Null
Send-Verb 'wait 5' -Quiet | Out-Null
Send-Verb 'key escape' -Quiet | Out-Null
Send-Verb 'wait 5' -Quiet | Out-Null

$armed = Region-Count (Get-Inspect)
Check 'one Delete click only arms, it does not delete' ($armed -eq 2) "chunks=$armed"

# Both clicks inside the panel's three second confirm window, which is wall clock rather than
# ticks. Getting this wrong does not fail - it re-arms, and the region quietly survives, which is
# how this check was first written and first wrong.
Send-Verb 'cmd ckc admin_panel' | Out-Null
Send-Verb 'wait 20' -Quiet | Out-Null
Click-At (Row-Point $gui 0) 'the owner row opens a third time' | Out-Null
Send-Verb 'wait 5' -Quiet | Out-Null
Click-At (Delete-Point $gui 0) 'Delete arms' | Out-Null
Send-Verb 'wait 5' -Quiet | Out-Null
Click-At (Delete-Point $gui 0) 'Delete confirms' | Out-Null
Send-Verb 'wait 20' -Quiet | Out-Null

$left = Region-Count (Get-Inspect)
Check 'the second Delete click inside the window removed the region' ($left -eq 0) "chunks=$left"

# ---------------------------------------------------------------- 3. escape

'--- 3. escape closes the panel -----------------------------------'
Send-Verb 'cmd ckc admin_panel' | Out-Null
Send-Verb 'wait 20' -Quiet | Out-Null
$reply = Send-Verb 'key escape' -Quiet
Check 'escape closes the panel' `
    ($reply -match 'handled=True' -and $reply -match 'now=none') "reply: $reply"

''
if ($script:Failures -eq 0) { 'ALL ADMIN ASSERTIONS PASSED' } else { ("FAILURES: " + $script:Failures) }
$client.Close()

# THE LAST THING THIS PASS DOES, so a runner can tell a finished run from one that died partway.
# PASS and FAIL counts cannot make that distinction: a pass that dies after four checks reads from
# outside as a green four-check run, and one did - strict mode stopped this script at an unguarded
# .Count and the runner reported "OK ... green" over two checks of the twenty it contains.
'PASS-COMPLETE'
