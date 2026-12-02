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
