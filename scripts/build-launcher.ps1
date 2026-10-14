# Generates the launcher .bat files shipped in dist\PhotoAlbum.
#
# Why this script exists: cmd.exe in a Chinese Windows environment reads batch
# files using codepage 936 (GBK). A .bat that contains Chinese text must
# therefore be written as GBK + CRLF, otherwise cmd misparses the following
# lines. Meanwhile editors and git prefer UTF-8, so the readable source of truth
# lives in scripts\launcher\*.bat.txt (UTF-8) and this script emits the GBK copy.
#
# Usage: powershell -ExecutionPolicy Bypass -File scripts\build-launcher.ps1

param(
    [string]$Source = (Join-Path $PSScriptRoot "launcher"),
    [string]$Dest = (Join-Path (Split-Path $PSScriptRoot -Parent) "dist\PhotoAlbum")
)

$gbk = [Text.Encoding]::GetEncoding(936)

if (-not (Test-Path $Dest)) {
    New-Item -ItemType Directory -Path $Dest -Force | Out-Null
}

Get-ChildItem -Path $Source -Filter "*.bat.txt" | ForEach-Object {
    $name = $_.Name -replace '\.txt$', ''
    $text = [IO.File]::ReadAllText($_.FullName, [Text.Encoding]::UTF8)
    $text = $text -replace "`r`n", "`n" -replace "`n", "`r`n"
    $out = Join-Path $Dest $name
    [IO.File]::WriteAllText($out, $text, $gbk)
    Write-Host ("wrote " + $out + " (" + $text.Length + " chars)")
}
