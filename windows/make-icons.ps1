$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

function New-M3Icon([string]$outPath, [string]$bgHex, [string]$fgHex, [bool]$isHost) {
    $sizes = @(16, 32, 48, 64, 128, 256)
    $pngs = @()
    $bgCol = [System.Drawing.ColorTranslator]::FromHtml($bgHex)
    $fgCol = [System.Drawing.ColorTranslator]::FromHtml($fgHex)

    foreach ($sz in $sizes) {
        $bmp = New-Object System.Drawing.Bitmap($sz, $sz)
        $g = [System.Drawing.Graphics]::FromImage($bmp)
        $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
        $g.Clear([System.Drawing.Color]::Transparent)

        $cx = $sz * 0.5; $cy = $sz * 0.5
        $rBase = $sz * 0.43; $rAmp = $sz * 0.045
        $pts = New-Object 'System.Collections.Generic.List[System.Drawing.PointF]'
        for ($i = 0; $i -lt 72; $i++) {
            $th = ($i * 2.0 * [Math]::PI) / 72.0
            $r = $rBase + $rAmp * [Math]::Cos(12.0 * $th)
            $pts.Add((New-Object System.Drawing.PointF([float]($cx + $r * [Math]::Cos($th)), [float]($cy + $r * [Math]::Sin($th)))))
        }
        $bgBrush = New-Object System.Drawing.SolidBrush($bgCol)
        $g.FillPolygon($bgBrush, $pts.ToArray())
        $bgBrush.Dispose()

        $fgBrush = New-Object System.Drawing.SolidBrush($fgCol)
        $penW = [Math]::Max(1.5, $sz * 0.075)
        $pen = New-Object System.Drawing.Pen($fgCol, [float]$penW)
        $pen.StartCap = [System.Drawing.Drawing2D.LineCap]::Round
        $pen.EndCap = [System.Drawing.Drawing2D.LineCap]::Round

        if ($isHost) {
            # Host: stacked server/link bars with node dot
            $y1 = [float]($sz * 0.36); $y2 = [float]($sz * 0.50); $y3 = [float]($sz * 0.64)
            $g.DrawLine($pen, [float]($sz * 0.30), $y1, [float]($sz * 0.70), $y1)
            $g.DrawLine($pen, [float]($sz * 0.30), $y2, [float]($sz * 0.70), $y2)
            $g.DrawLine($pen, [float]($sz * 0.30), $y3, [float]($sz * 0.56), $y3)
            $dr = [float]($sz * 0.065)
            $g.FillEllipse($fgBrush, [float]($sz * 0.68 - $dr), [float]($y3 - $dr), $dr * 2, $dr * 2)
        } else {
            # Client: converging multi-link bars + arrow
            $g.DrawLine($pen, [float]($sz * 0.27), [float]($sz * 0.42), [float]($sz * 0.54), [float]($sz * 0.42))
            $g.DrawLine($pen, [float]($sz * 0.33), [float]($sz * 0.58), [float]($sz * 0.58), [float]($sz * 0.58))
            $arrow = @(
                (New-Object System.Drawing.PointF([float]($sz * 0.56), [float]($sz * 0.32))),
                (New-Object System.Drawing.PointF([float]($sz * 0.76), [float]($sz * 0.50))),
                (New-Object System.Drawing.PointF([float]($sz * 0.56), [float]($sz * 0.68)))
            )
            $g.FillPolygon($fgBrush, $arrow)
        }

        $pen.Dispose(); $fgBrush.Dispose(); $g.Dispose()
        $ms = New-Object System.IO.MemoryStream
        $bmp.Save($ms, [System.Drawing.Imaging.ImageFormat]::Png)
        $bmp.Dispose()
        $pngs += ,$ms.ToArray()
        $ms.Dispose()
    }

    $fs = [System.IO.File]::Create($outPath)
    $bw = New-Object System.IO.BinaryWriter($fs)
    $bw.Write([uint16]0); $bw.Write([uint16]1); $bw.Write([uint16]$sizes.Count)
    $offset = 6 + 16 * $sizes.Count
    for ($i = 0; $i -lt $sizes.Count; $i++) {
        $s = $sizes[$i]
        $bw.Write([byte]($(if ($s -ge 256) { 0 } else { $s })))
        $bw.Write([byte]($(if ($s -ge 256) { 0 } else { $s })))
        $bw.Write([byte]0); $bw.Write([byte]0)
        $bw.Write([uint16]1); $bw.Write([uint16]32)
        $bw.Write([uint32]$pngs[$i].Length)
        $bw.Write([uint32]$offset)
        $offset += $pngs[$i].Length
    }
    for ($i = 0; $i -lt $sizes.Count; $i++) { $bw.Write($pngs[$i]) }
    $bw.Close(); $fs.Close()
}

New-M3Icon (Join-Path $PSScriptRoot 'MaterialHost.ico')   '#4F378B' '#EADDFF' $true
New-M3Icon (Join-Path $PSScriptRoot 'MaterialClient.ico') '#004F58' '#9EEFFD' $false
Write-Host "Generated MaterialHost.ico and MaterialClient.ico"
