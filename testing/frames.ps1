# Reading the captures: comparing two frames, and laying a run out for a human to look at.
#
# HOW THE VISUAL ASSERTIONS WORK, and why they are not golden images.
#
# A golden image says "this run looks like the run I blessed". Across Minecraft versions that is
# worthless - lighting, fog, the sky and the renderer itself all legitimately differ, so a pixel
# diff fails on changes that are correct. Across runs of ONE version it is useful, but it needs a
# blessed image to exist and to be re-blessed every time anything changes on purpose.
#
# These assertions compare two frames from the SAME run instead: the camera is parked, the frame is
# captured, the world is changed, and the frame is captured again from the identical position. The
# difference between them is the change, by construction. Nothing has to be blessed, nothing has to
# be re-blessed, and the assertion means the same thing on every Minecraft version.
#
# What it cannot tell you is whether the result is BEAUTIFUL. That is what the contact sheet and
# your eyes are for.

Add-Type -AssemblyName System.Drawing

function Get-Frame {
    param([string] $Path)
    $bmp = [System.Drawing.Bitmap]::FromFile((Resolve-Path $Path))
    try {
        $rect = New-Object System.Drawing.Rectangle 0, 0, $bmp.Width, $bmp.Height
        $data = $bmp.LockBits($rect,
            [System.Drawing.Imaging.ImageLockMode]::ReadOnly,
            [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
        $bytes = New-Object byte[] ($data.Stride * $bmp.Height)
        [System.Runtime.InteropServices.Marshal]::Copy($data.Scan0, $bytes, 0, $bytes.Length)
        $bmp.UnlockBits($data)
        return @{ Bytes = $bytes; Width = $bmp.Width; Height = $bmp.Height; Stride = $data.Stride }
    } finally {
        $bmp.Dispose()
    }
}

# How much of the frame changed, and where.
#
# IgnoreBottom cuts off a strip at the bottom before comparing. The hotbar lives there, and so does
# the held item, which sways for a few frames after any movement and would otherwise register as a
# change in every single comparison.
function Compare-Frames {
    param(
        [string] $Before,
        [string] $After,
        [int] $Threshold = 24,
        [int] $IgnoreBottom = 120
    )
    $a = Get-Frame $Before
    $b = Get-Frame $After
    if ($a.Width -ne $b.Width -or $a.Height -ne $b.Height) {
        throw "frames differ in size: $Before is $($a.Width)x$($a.Height), $After is $($b.Width)x$($b.Height)"
    }

    $height = $a.Height - $IgnoreBottom
    $changed = 0
    $total = 0
    $minX = $a.Width; $maxX = -1; $minY = $height; $maxY = -1

    for ($y = 0; $y -lt $height; $y++) {
        $row = $y * $a.Stride
        for ($x = 0; $x -lt $a.Width; $x++) {
            $i = $row + $x * 4
            $d = [Math]::Abs($a.Bytes[$i] - $b.Bytes[$i]) +
                 [Math]::Abs($a.Bytes[$i + 1] - $b.Bytes[$i + 1]) +
                 [Math]::Abs($a.Bytes[$i + 2] - $b.Bytes[$i + 2])
            $total++
            if ($d -gt $Threshold) {
                $changed++
                if ($x -lt $minX) { $minX = $x }
                if ($x -gt $maxX) { $maxX = $x }
                if ($y -lt $minY) { $minY = $y }
                if ($y -gt $maxY) { $maxY = $y }
            }
        }
    }

    return @{
        Changed  = $changed
        Total    = $total
        Fraction = if ($total -gt 0) { $changed / $total } else { 0 }
        Box      = if ($maxX -ge 0) { @{ MinX = $minX; MaxX = $maxX; MinY = $minY; MaxY = $maxY } } else { $null }
    }
}


# WHICH COLOURS GAINED GROUND between two frames, by hue.
#
# WHY THIS EXISTS, and why Compare-Frames above is not enough. Compare-Frames answers "did these
# two frames differ", and a parked camera answers yes to that on its own: terrain re-renders,
# sub-pixel settling and dithering move tens of thousands of pixels between two captures where
# nothing happened. Run against a Forge build whose curtain was being culled out of the frame
# graph - drawing nothing whatever in the level - every Compare-Frames assertion in the visual
# pass passed, and the capture was bare grass. The difference was real and was never the mod's.
#
# This asks the question that actually distinguishes them: did a BLOCK OF ONE COLOUR arrive?
#
# The curtain is drawn in the region's own colour, Mth.hsvToRgb(hue, 0.85, 1.0) - vivid by
# construction - with the corner posts at alpha 204/255 and the ground glow at 235/255, so those
# pixels land very near the pure colour, and the body of the curtain at 64/255 still carries it.
# Alpha blending can only move a pixel TOWARD the curtain's colour, so a curtain appearing dumps
# a large population into ONE hue bin. Camera noise has no hue of its own - it nudges pixels
# whichever way the terrain underneath happens to go - so it spreads thinly over every bin. The
# gain in the single best bin therefore separates a drawn curtain from a restless camera, and the
# pass measures its own noise floor at startup rather than trusting a number picked here.
#
# The hue is not known in advance and cannot be: it comes from the region's UUID hash, so it is a
# different colour every run. That is why this reports the best bin rather than looking for one.
function Get-HueHistogram {
    param([hashtable] $Frame, [int] $IgnoreBottom, [double] $MinSaturation, [double] $MinValue,
          [int] $Bins, [int] $Step)
    $hist = New-Object 'int[]' $Bins
    $kept = 0
    $sampled = 0
    $height = $Frame.Height - $IgnoreBottom
    for ($y = 0; $y -lt $height; $y += $Step) {
        $row = $y * $Frame.Stride
        for ($x = 0; $x -lt $Frame.Width; $x += $Step) {
            $i = $row + $x * 4
            # Format32bppArgb is stored B,G,R,A on a little-endian machine.
            $bl = $Frame.Bytes[$i]; $gr = $Frame.Bytes[$i + 1]; $rd = $Frame.Bytes[$i + 2]
            $sampled++
            $max = $rd; if ($gr -gt $max) { $max = $gr }; if ($bl -gt $max) { $max = $bl }
            if ($max -lt ($MinValue * 255)) { continue }
            $min = $rd; if ($gr -lt $min) { $min = $gr }; if ($bl -lt $min) { $min = $bl }
            $delta = $max - $min
            if ($delta -lt ($MinSaturation * $max)) { continue }
            # Hue in degrees, the usual six-sector form.
            if ($max -eq $rd)     { $h = 60.0 * (((($gr - $bl) / [double]$delta) % 6.0)) }
            elseif ($max -eq $gr) { $h = 60.0 * ((($bl - $rd) / [double]$delta) + 2.0) }
            else                  { $h = 60.0 * ((($rd - $gr) / [double]$delta) + 4.0) }
            if ($h -lt 0) { $h += 360.0 }
            $bin = [int] ([math]::Floor($h / (360.0 / $Bins)))
            if ($bin -ge $Bins) { $bin = $Bins - 1 }
            $hist[$bin]++
            $kept++
        }
    }
    return @{ Hist = $hist; Kept = $kept; Sampled = $sampled }
}

function Measure-ColourGain {
    param(
        [string] $Before,
        [string] $After,
        [int] $IgnoreBottom = 120,
        # MinSaturation 0.6 IS LOAD-BEARING, and 0.5 very nearly shipped.
        #
        # Superflat grass renders at a saturation of almost exactly 0.5 - measured at 0.49 from
        # the pass's raised camera and 0.52 from ground level, the same grass in the same world.
        # A gate at 0.5 therefore sits ON TOP of the dominant colour of the scene and the reading
        # becomes a coin toss on lighting: the two frames above gave 28 and 76712 kept pixels.
        # At 0.6 grass is out of the running in both, measured, and the curtain is barely dented
        # - the weakest scenario kept 326 pixels of 76860 against zero from an empty scene, and
        # zero from a build that drew nothing. Anything the mod draws is vivid by construction
        # (hsvToRgb at s=0.85) so it has room to spare; the scenery does not.
        [double] $MinSaturation = 0.6,
        [double] $MinValue = 0.25,
        [int] $Bins = 36,
        [int] $Step = 2
    )
    $a = Get-Frame $Before
    $b = Get-Frame $After
    if ($a.Width -ne $b.Width -or $a.Height -ne $b.Height) {
        throw "frames differ in size: $Before is $($a.Width)x$($a.Height), $After is $($b.Width)x$($b.Height)"
    }
    $ha = Get-HueHistogram $a $IgnoreBottom $MinSaturation $MinValue $Bins $Step
    $hb = Get-HueHistogram $b $IgnoreBottom $MinSaturation $MinValue $Bins $Step

    $bestBin = -1
    $bestGain = 0
    for ($i = 0; $i -lt $Bins; $i++) {
        $g = $hb.Hist[$i] - $ha.Hist[$i]
        if ($g -gt $bestGain) { $bestGain = $g; $bestBin = $i }
    }
    $degrees = -1
    if ($bestBin -ge 0) { $degrees = [int] (($bestBin + 0.5) * (360.0 / $Bins)) }
    $frac = 0.0
    if ($ha.Sampled -gt 0) { $frac = $bestGain / [double] $ha.Sampled }
    # TWO READINGS, because the two kinds of change here need different questions asked.
    #
    # Gain is the delta in the best bin: right for a change that only ADDS, like the chunk map
    # arriving in a corner of a frame that already has a curtain in it.
    #
    # Present is the best bin of the AFTER frame alone, ignoring the before entirely: right for
    # the curtain, whose scenarios add and remove at once. Linking a third chunk to a line of two
    # deletes the wall nearest the camera - it has just become interior - and puts the new wall a
    # chunk further off and smaller in frame. Measured, that is a NET LOSS: 2994 saturated pixels
    # before and 753 after, for a gain of exactly ZERO. The curtain was plainly on screen the
    # whole time, 412 pixels of it in one hue, and the delta said nothing had arrived at all.
    #
    # Present is only a fair question because of what the floor frames show: a superflat noon
    # scene with no curtain in it holds NO pixels this vivid, so anything concentrated and
    # saturated in this scene is the mod. The pass asserts that at startup rather than trusting
    # it, because it is a claim about the scenery and the scenery can change.
    $afterBin = -1
    $afterBest = 0
    for ($i = 0; $i -lt $Bins; $i++) {
        if ($hb.Hist[$i] -gt $afterBest) { $afterBest = $hb.Hist[$i]; $afterBin = $i }
    }
    $afterDegrees = -1
    if ($afterBin -ge 0) { $afterDegrees = [int] (($afterBin + 0.5) * (360.0 / $Bins)) }
    $afterFrac = 0.0
    if ($hb.Sampled -gt 0) { $afterFrac = $afterBest / [double] $hb.Sampled }

    return @{
        BestBin        = $bestBin
        BestHue        = $degrees
        Gain           = $bestGain
        Fraction       = $frac
        Present        = $afterBest
        PresentHue     = $afterDegrees
        PresentFraction = $afterFrac
        Sampled        = $ha.Sampled
        BeforeKept     = $ha.Kept
        AfterKept      = $hb.Kept
    }
}
# One page per run, every frame on it, so reviewing a pass is a scroll rather than opening thirty
# files. Before and after sit side by side because that is the pair the assertion was made on, and
# a difference that is technically present but visually wrong is only obvious next to its control.
function New-ContactSheet {
    param(
        [string] $ShotDir,
        [string] $OutFile,
        [object[]] $Rows
    )
    $sb = New-Object System.Text.StringBuilder
    [void] $sb.AppendLine('<!DOCTYPE html>')
    [void] $sb.AppendLine('<html lang="en"><head><meta charset="utf-8">')
    [void] $sb.AppendLine('<title>Chunk Connector visual pass</title>')
    [void] $sb.AppendLine(@'
<style>
  :root { color-scheme: light dark; --bg:#faf9f7; --fg:#1a1a18; --mut:#6b6b66; --line:#e3e1dd; --ok:#1f7a45; --bad:#b3261e; }
  @media (prefers-color-scheme: dark) { :root { --bg:#16161a; --fg:#ececf0; --mut:#9a9aa3; --line:#2c2c33; --ok:#4ac97e; --bad:#ff6b5e; } }
  body { margin:0; padding:32px 16px 64px; background:var(--bg); color:var(--fg);
         font:15px/1.5 ui-sans-serif,system-ui,-apple-system,"Segoe UI",sans-serif; }
  .wrap { max-width:1100px; margin:0 auto; }
  h1 { font-size:22px; margin:0 0 4px; letter-spacing:-0.01em; }
  .sub { color:var(--mut); margin:0 0 32px; font-size:13px; }
  section { border-top:1px solid var(--line); padding:24px 0; }
  h2 { font-size:16px; margin:0 0 2px; }
  .note { color:var(--mut); font-size:13px; margin:0 0 14px; }
  .pair { display:grid; grid-template-columns:1fr 1fr; gap:12px; }
  @media (max-width:720px) { .pair { grid-template-columns:1fr; } }
  figure { margin:0; }
  figcaption { color:var(--mut); font-size:12px; margin-top:6px; }
  img { width:100%; height:auto; display:block; border:1px solid var(--line); border-radius:6px; background:#000; }
  .verdict { font-size:13px; font-weight:600; }
  .pass { color:var(--ok); } .fail { color:var(--bad); }
</style>
</head><body><div class="wrap">
'@)
    [void] $sb.AppendLine('<h1>Chunk Connector &mdash; visual pass</h1>')
    [void] $sb.AppendLine('<p class="sub">' + (Get-Date -Format 'yyyy-MM-dd HH:mm') +
        ' &middot; each pair is one camera, before and after the change it is testing</p>')

    foreach ($r in $Rows) {
        [void] $sb.AppendLine('<section>')
        [void] $sb.AppendLine('<h2>' + $r.Title + '</h2>')
        [void] $sb.AppendLine('<p class="note">' + $r.Note + '</p>')
        [void] $sb.AppendLine('<div class="pair">')
        foreach ($shot in $r.Shots) {
            [void] $sb.AppendLine('<figure><img src="' + $shot.File + '" alt="' + $shot.Caption + '">')
            [void] $sb.AppendLine('<figcaption>' + $shot.Caption + '</figcaption></figure>')
        }
        [void] $sb.AppendLine('</div>')
        if ($r.Verdict) {
            $cls = if ($r.Passed) { 'pass' } else { 'fail' }
            [void] $sb.AppendLine('<p class="verdict ' + $cls + '">' + $r.Verdict + '</p>')
        }
        [void] $sb.AppendLine('</section>')
    }

    [void] $sb.AppendLine('</div></body></html>')
    Set-Content -Path $OutFile -Value $sb.ToString() -Encoding utf8
}
