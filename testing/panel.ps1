# Driving the admin panel: where its controls are, and clicking them.
#
# WHY THIS IS A MODULE. admin-pass drives the panel in single player; server-pass drives the same
# panel across a real socket to a dedicated server. The panel's layout is one set of rules, and
# two copies of those rules is one copy that can go stale without anything failing - the stale one
# would simply click somewhere harmless and report `handled=false`, three steps from the cause.
#
#     . (Join-Path $PSScriptRoot 'panel.ps1')
#
# WHAT THE CALLER MUST ALREADY HAVE. Gui-Size and Click-At need to talk to the harness and to
# record a result, and both of those belong to the pass: the socket is the pass's, and so is the
# failure counter. PowerShell resolves a function call at call time, so a Send-Verb and a Check
# defined in the dot-sourcing script are found from in here - which works, and is exactly the kind
# of invisible coupling this file's own comments warn about elsewhere. Assert-Panel-Host makes it
# loud instead: call it once after dot-sourcing and a missing dependency names itself immediately.
function Assert-Panel-Host {
    foreach ($needed in @('Send-Verb', 'Check')) {
        if (-not (Get-Command $needed -ErrorAction SilentlyContinue)) {
            throw "panel.ps1 needs a '$needed' function defined by the calling pass; none is in scope"
        }
    }
}

# Panel geometry is in GUI UNITS, not pixels. AdminPanelScreen lays itself out in the scaled
# coordinate space Minecraft gives a Screen, so every number here is in those units. The harness
# takes the same units and echoes the pixel equivalent so a mix-up shows up in the log.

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
        throw ("panel.ps1: row $i would be clicked at y=$y, outside the list viewport " +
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

# Where the player is, as the harness reports it. Used to tell whether Go actually moved anyone,
# which is the only evidence that AdminService.teleport ran and ran absolutely.
function Player-Position {
    $s = Send-Verb 'status' -Quiet
    $mx = [regex]::Match($s, 'x=(-?[\d.]+)')
    $mz = [regex]::Match($s, 'z=(-?[\d.]+)')
    return @{
        X   = if ($mx.Success) { [double] $mx.Groups[1].Value } else { -99999 }
        Z   = if ($mz.Success) { [double] $mz.Groups[1].Value } else { -99999 }
        Raw = $s
    }
}
