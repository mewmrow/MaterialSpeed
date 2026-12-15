# Generates a crisp multi-resolution Material 3 Expressive icon (MaterialSpeed.ico)
# Sizes: 16, 32, 48, 256 (PNG-compressed ICO entries — tiny & sharp at all DPIs)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

$outIco = Join-Path $PSScriptRoot 'MaterialSpeed.ico'
$sizes = @(16, 32, 48, 256)
$pngBuffers = @()

function Render-M3Icon([int]$sz) {
    $bmp = New-Object System.Drawing.Bitmap($sz, $sz, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
    $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $g.Clear([System.Drawing.Color]::Transparent)

    $cx = $sz / 2.0
    $cy = $sz / 2.0

    # 12-lobe Material 3 Expressive Scallop badge
    $path = New-Object System.Drawing.Drawing2D.GraphicsPath
    $steps = 180
    $pts = New-Object 'System.Drawing.PointF[]' $steps
    $baseR = $sz * 0.445
    $amp = $sz * 0.036
    for ($i = 0; $i -lt $steps; $i++) {
        $theta = ($i / [double]$steps) * [Math]::PI * 2.0
        $r = $baseR + $amp * [Math]::Cos(12.0 * $theta)
        $pts[$i] = New-Object System.Drawing.PointF([float]($cx + $r * [Math]::Cos($theta)), [float]($cy + $r * [Math]::Sin($theta)))
    }
    $path.AddClosedCurve($pts, 0.25)

    $rect = New-Object System.Drawing.RectangleF(0, 0, $sz, $sz)
    $bgBrush = New-Object System.Drawing.Drawing2D.LinearGradientBrush(
        $rect,
        [System.Drawing.Color]::FromArgb(255, 127, 103, 190),
        [System.Drawing.Color]::FromArgb(255, 79, 55, 139),
        45.0
    )
    $g.FillPath($bgBrush, $path)

    # Subtle inner tonal highlight ring
    $ringPen = New-Object System.Drawing.Pen([System.Drawing.Color]::FromArgb(60, 234, 221, 255), [float]([Math]::Max(1.0, $sz * 0.018)))
    $g.DrawPath($ringPen, $path)

    # Speedometer arc (240 deg)
    $arcR = $sz * 0.275
    $arcRect = New-Object System.Drawing.RectangleF([float]($cx - $arcR), [float]($cy - $arcR), [float]($arcR * 2), [float]($arcR * 2))
    $arcBrush = New-Object System.Drawing.Drawing2D.LinearGradientBrush(
        $arcRect,
        [System.Drawing.Color]::FromArgb(255, 239, 184, 200),
        [System.Drawing.Color]::FromArgb(255, 234, 221, 255),
        -35.0
    )
    $arcPen = New-Object System.Drawing.Pen($arcBrush, [float]([Math]::Max(1.8, $sz * 0.082)))
    $arcPen.StartCap = [System.Drawing.Drawing2D.LineCap]::Round
    $arcPen.EndCap = [System.Drawing.Drawing2D.LineCap]::Round
    $g.DrawArc($arcPen, $arcRect, 150.0, 240.0)

    # Crisp Expressive Lightning Bolt in center
    $s = $sz / 64.0
    $boltPts = [System.Drawing.PointF[]]@(
        (New-Object System.Drawing.PointF([float](34.2 * $s), [float](19.5 * $s))),
        (New-Object System.Drawing.PointF([float](24.5 * $s), [float](33.4 * $s))),
        (New-Object System.Drawing.PointF([float](31.1 * $s), [float](33.4 * $s))),
        (New-Object System.Drawing.PointF([float](29.4 * $s), [float](45.2 * $s))),
        (New-Object System.Drawing.PointF([float](40.5 * $s), [float](30.2 * $s))),
        (New-Object System.Drawing.PointF([float](33.8 * $s), [float](30.2 * $s)))
    )
    $boltBrush = New-Object System.Drawing.SolidBrush([System.Drawing.Color]::White)
    $g.FillPolygon($boltBrush, $boltPts)

    $ms = New-Object System.IO.MemoryStream
    $bmp.Save($ms, [System.Drawing.Imaging.ImageFormat]::Png)
    $bytes = $ms.ToArray()

    $ms.Dispose(); $boltBrush.Dispose(); $arcPen.Dispose(); $arcBrush.Dispose()
    $ringPen.Dispose(); $bgBrush.Dispose(); $path.Dispose(); $g.Dispose(); $bmp.Dispose()
    return ,$bytes
}

foreach ($sz in $sizes) {
    $pngBuffers += ,(Render-M3Icon $sz)
}

# Write standard ICO container with PNG images
$fs = [System.IO.File]::Create($outIco)
$bw = New-Object System.IO.BinaryWriter($fs)
$bw.Write([UInt16]0)             # Reserved
$bw.Write([UInt16]1)             # Type = ICO
$bw.Write([UInt16]$sizes.Count)  # Image count

$offset = 6 + 16 * $sizes.Count
for ($i = 0; $i -lt $sizes.Count; $i++) {
    $sz = $sizes[$i]
    $data = $pngBuffers[$i]
    $dim = if ($sz -ge 256) { [byte]0 } else { [byte]$sz }
    $bw.Write($dim)
    $bw.Write($dim)
    $bw.Write([byte]0)
    $bw.Write([byte]0)
    $bw.Write([UInt16]1)
    $bw.Write([UInt16]32)
    $bw.Write([UInt32]$data.Length)
    $bw.Write([UInt32]$offset)
    $offset += $data.Length
}
for ($i = 0; $i -lt $sizes.Count; $i++) {
    $bw.Write($pngBuffers[$i])
}
$bw.Close()
$fs.Close()

$info = Get-Item $outIco
Write-Host ("Generated Material 3 icon: {0} ({1:N1} KB)" -f $info.FullName, ($info.Length / 1KB))
