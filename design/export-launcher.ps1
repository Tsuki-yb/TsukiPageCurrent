$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

$source = [System.Drawing.Bitmap]::new((Join-Path $PSScriptRoot 'tpc-emblem.png'))
$res = Join-Path $PSScriptRoot '..\app\src\main\res'

function New-Graphics($bitmap) {
    $graphics = [System.Drawing.Graphics]::FromImage($bitmap)
    $graphics.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $graphics.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $graphics.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
    return $graphics
}

function Add-Emblem($graphics, [int]$size, [double]$scale) {
    $edge = [int][Math]::Round($size * $scale)
    $start = [int][Math]::Round(($size - $edge) / 2.0)
    $graphics.DrawImage($source, [System.Drawing.Rectangle]::new($start, $start, $edge, $edge),
        0, 0, $source.Width, $source.Height, [System.Drawing.GraphicsUnit]::Pixel)
}

function Save-Png($bitmap, [string]$path) {
    [System.IO.Directory]::CreateDirectory((Split-Path -Parent $path)) | Out-Null
    $bitmap.Save($path, [System.Drawing.Imaging.ImageFormat]::Png)
}

function New-LegacyIcon([int]$size) {
    $tile = [System.Drawing.Bitmap]::new($size, $size, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $graphics = New-Graphics $tile
    $outline = [System.Drawing.Drawing2D.GraphicsPath]::new()
    $gradient = [System.Drawing.Drawing2D.LinearGradientBrush]::new(
        [System.Drawing.PointF]::new(0, 0), [System.Drawing.PointF]::new($size, $size),
        [System.Drawing.ColorTranslator]::FromHtml('#2B2654'), [System.Drawing.ColorTranslator]::FromHtml('#101326'))
    try {
        $diameter = [float]($size * .45)
        $opposite = $size - $diameter
        $outline.AddArc(0, 0, $diameter, $diameter, 180, 90)
        $outline.AddArc($opposite, 0, $diameter, $diameter, 270, 90)
        $outline.AddArc($opposite, $opposite, $diameter, $diameter, 0, 90)
        $outline.AddArc(0, $opposite, $diameter, $diameter, 90, 90)
        $outline.CloseFigure()
        $graphics.FillPath($gradient, $outline)
        Add-Emblem $graphics $size .95
        return $tile
    } catch {
        $tile.Dispose()
        throw
    } finally {
        $gradient.Dispose()
        $outline.Dispose()
        $graphics.Dispose()
    }
}

try {
    $foreground = [System.Drawing.Bitmap]::new(432, 432, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    try {
        $graphics = New-Graphics $foreground
        try { Add-Emblem $graphics 432 .66 } finally { $graphics.Dispose() }
        Save-Png $foreground (Join-Path $res 'drawable-nodpi\tpc_icon_foreground.png')
    } finally { $foreground.Dispose() }

    $densities = [ordered]@{ mdpi = 48; hdpi = 72; xhdpi = 96; xxhdpi = 144; xxxhdpi = 192 }
    foreach ($density in $densities.GetEnumerator()) {
        $tile = New-LegacyIcon $density.Value
        try { Save-Png $tile (Join-Path $res "mipmap-$($density.Key)\ic_launcher.png") } finally { $tile.Dispose() }
    }
    $preview = New-LegacyIcon 512
    try { Save-Png $preview (Join-Path $PSScriptRoot 'tpc-icon-preview.png') } finally { $preview.Dispose() }
} finally {
    $source.Dispose()
}
