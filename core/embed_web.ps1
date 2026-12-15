# Generates core/web_assets.h from shared web/ files (zero external deps)
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$webDir = Join-Path $root 'web'
$outHeader = Join-Path $PSScriptRoot 'web_assets.h'

$files = @(
    @{ Name = 'index.html';  Sym = 'ms_asset_index_html'  },
    @{ Name = 'styles.css';  Sym = 'ms_asset_styles_css'  },
    @{ Name = 'app.js';      Sym = 'ms_asset_app_js'      },
    @{ Name = 'favicon.svg'; Sym = 'ms_asset_favicon_svg' }
)

$sb = New-Object System.Text.StringBuilder
[void]$sb.AppendLine('/* Auto-generated from web/ - do not edit manually */')
[void]$sb.AppendLine('#ifndef MS_WEB_ASSETS_H')
[void]$sb.AppendLine('#define MS_WEB_ASSETS_H')
[void]$sb.AppendLine('#include <stddef.h>')
[void]$sb.AppendLine('')

foreach ($f in $files) {
    $path = Join-Path $webDir $f.Name
    $bytes = [System.IO.File]::ReadAllBytes($path)
    $sym = $f.Sym
    [void]$sb.AppendLine("static const unsigned char ${sym}[] = {")
    for ($i = 0; $i -lt $bytes.Length; $i += 16) {
        $end = [Math]::Min($i + 16, $bytes.Length)
        $line = New-Object System.Text.StringBuilder
        [void]$line.Append('  ')
        for ($j = $i; $j -lt $end; $j++) {
            [void]$line.AppendFormat('0x{0:x2}', $bytes[$j])
            if ($j + 1 -lt $bytes.Length) { [void]$line.Append(',') }
        }
        [void]$sb.AppendLine($line.ToString())
    }
    [void]$sb.AppendLine('};')
    [void]$sb.AppendLine("static const size_t ${sym}_len = $($bytes.Length);")
    [void]$sb.AppendLine('')
}

[void]$sb.AppendLine('#endif')
[System.IO.File]::WriteAllText($outHeader, $sb.ToString(), [System.Text.Encoding]::ASCII)
Write-Host ("Generated {0} ({1:N1} KB)" -f $outHeader, ((Get-Item $outHeader).Length / 1KB))
