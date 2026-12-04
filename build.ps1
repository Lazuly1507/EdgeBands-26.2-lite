param(
    [string] $MinecraftDir = (Join-Path $env:APPDATA '.minecraft'),
    [string] $JavaHome = $env:JAVA_HOME,
    [string] $FabricApi = (Join-Path $MinecraftDir 'mods/fabric-api-0.161.0+26.2.jar'),
    [string] $ModMenu = (Join-Path $MinecraftDir 'mods/modmenu-20.0.3.jar'),
    [switch] $QA
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
if (!$JavaHome) { throw 'Set JAVA_HOME or pass -JavaHome for a JDK 25 installation.' }
if (!(Test-Path -LiteralPath $ModMenu)) { throw 'Pass -ModMenu with the installed Mod Menu JAR for 26.2.' }

Add-Type -AssemblyName System.IO.Compression.FileSystem
Add-Type -AssemblyName System.Drawing
$build = Join-Path $PSScriptRoot 'build'
$dist = Join-Path $PSScriptRoot 'dist'
$classes = Join-Path $build 'classes'
$apiDir = Join-Path $build 'api'
New-Item -ItemType Directory -Force $classes,$apiDir,$dist | Out-Null
$archive = [IO.Compression.ZipFile]::OpenRead($FabricApi)
try {
    $apiFiles = foreach($entry in $archive.Entries) {
        if ($entry.FullName -like 'META-INF/jars/*.jar') {
            $path = Join-Path $apiDir $entry.Name
            [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $path, $true)
            $path
        }
    }
} finally { $archive.Dispose() }

$version = Get-Content (Join-Path $MinecraftDir 'versions/26.2/26.2.json') -Raw | ConvertFrom-Json
$loader = 'net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar'
$dependencies = @((Join-Path $MinecraftDir 'versions/26.2/26.2.jar'),(Join-Path $MinecraftDir "libraries/$loader"))
$dependencies += $version.libraries | ForEach-Object {
    if ($_.downloads.artifact.url) {
        $relative = ([uri]$_.downloads.artifact.url).AbsolutePath.TrimStart('/')
        Join-Path $MinecraftDir ('libraries/' + $relative)
    }
} | Where-Object { Test-Path -LiteralPath $_ }
$classpath = ($dependencies + $apiFiles + $ModMenu) -join [IO.Path]::PathSeparator
$javaSources = @(Get-ChildItem (Join-Path $PSScriptRoot 'src') -Filter '*.java' -Recurse).FullName
& (Join-Path $JavaHome 'bin/javac.exe') --release 25 -classpath $classpath -d $classes $javaSources
$source = Join-Path $PSScriptRoot 'src'
& (Join-Path $JavaHome 'bin/jar.exe') --create --file (Join-Path $dist 'EdgeBands-0.3.12-lite+26.2.jar') -C $classes dev/edgebands -C $source fabric.mod.json -C $source assets

if ($QA) {
    $qaClasses = Join-Path $build 'qa-classes'
    $qaSrc = Join-Path $PSScriptRoot 'qa/src'
    $qaResources = Join-Path $PSScriptRoot 'qa/resources'
    $sodium = Join-Path $MinecraftDir 'mods/sodium-fabric-0.9.2+mc26.2.jar'
    $mixin = Join-Path $MinecraftDir 'libraries/net/fabricmc/sponge-mixin/0.17.5+mixin.0.8.7/sponge-mixin-0.17.5+mixin.0.8.7.jar'
    $qaClasspath = @($classpath,$sodium,$mixin) -join [IO.Path]::PathSeparator
    $qaSources = @(Get-ChildItem $qaSrc -Filter '*.java' -Recurse).FullName
    New-Item -ItemType Directory -Force $qaClasses | Out-Null
    & (Join-Path $JavaHome 'bin/javac.exe') --release 25 -proc:none -classpath $qaClasspath -d $qaClasses $qaSources
    & (Join-Path $JavaHome 'bin/jar.exe') --create --file (Join-Path $build 'EdgeBands-QA.jar') -C $qaClasses . -C $qaResources .
}

$metadata = '{"pack":{"description":"Edge Bands (Animated Accent Test) - two rim sprites","min_format":[88,0],"max_format":[88,0]}}'
$atlas = '{"sources":[{"type":"minecraft:single","resource":"edgebands:block/white"},{"type":"minecraft:single","resource":"edgebands:block/black"}]}'
$zipPath = Join-Path $dist 'EdgeBands-Material-Rims-26.2.zip'
$file = [IO.File]::Open($zipPath, [IO.FileMode]::Create)
$zip = [IO.Compression.ZipArchive]::new($file, [IO.Compression.ZipArchiveMode]::Create)
try {
    foreach ($item in @(@('pack.mcmeta',$metadata),@('assets/minecraft/atlases/blocks.json',$atlas))) {
        $writer = [IO.StreamWriter]::new($zip.CreateEntry($item[0]).Open())
        try { $writer.Write($item[1]) } finally { $writer.Dispose() }
    }
    foreach ($name in 'white','black') {
        $rgb = if ($name -eq 'white') { 255 } else { 0 }
        $bitmap = [Drawing.Bitmap]::new(32,32,[Drawing.Imaging.PixelFormat]::Format32bppArgb)
        $png = [IO.MemoryStream]::new()
        try {
            for ($y = 0; $y -lt 32; $y++) {
                $alpha = if ($name -eq 'white') {
                    if ($y -lt 16) { 255 } else { 254 }
                } elseif ($y -lt 16) { 146 } else { 72 }
                $pixel = [Drawing.Color]::FromArgb($alpha,$rgb,$rgb,$rgb)
                for ($x = 0; $x -lt 32; $x++) { $bitmap.SetPixel($x,$y,$pixel) }
            }
            $bitmap.Save($png,[Drawing.Imaging.ImageFormat]::Png)
            $output = $zip.CreateEntry("assets/edgebands/textures/block/$name.png").Open()
            try { $png.WriteTo($output) } finally { $output.Dispose() }
        } finally { $png.Dispose(); $bitmap.Dispose() }
    }
} finally { $zip.Dispose() }
