param(
    [string] $McJar = "",
    [string] $VtPack = "",
    [string] $OutZip = ""
)
$ErrorActionPreference = 'Stop'

if (!(Get-Command python -ErrorAction SilentlyContinue)) {
    throw "Can cai Python 3 truoc khi chay script nay."
}

$pyArgs = @((Join-Path $PSScriptRoot 'generate-baked-pack.py'))
if ($McJar)  { $pyArgs += @('--mc', $McJar) }
if ($VtPack) { $pyArgs += @('--vt', $VtPack) }
if ($OutZip) { $pyArgs += @('--out', $OutZip) }

& python @pyArgs
