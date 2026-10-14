# Build pipeline: frontend build -> embed into jar -> package -> copy to dist
# Usage: powershell -ExecutionPolicy Bypass -File scripts\build-app.ps1
#
# NOTE: keep this file ASCII-only. PowerShell 5.1 reads .ps1 files using the
# system codepage (936 on Chinese Windows), so non-ASCII text would break parsing.
param(
    [string]$DistDir = "d:\MyProject\Photooo\dist",
    [string]$JdkHome = "C:\Users\Lenovo\.jdks\corretto-21.0.3"
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot

Write-Host "== 1/4 build frontend =="
Push-Location (Join-Path $root "frontend")
try {
    npm run build
    if ($LASTEXITCODE -ne 0) { throw "frontend build failed" }
} finally {
    Pop-Location
}

Write-Host "== 2/4 copy frontend output into static =="
$src = Join-Path $root "frontend\dist"
$dst = Join-Path $root "src\main\resources\static"
if (Test-Path $dst) { Remove-Item $dst -Recurse -Force }
New-Item -ItemType Directory -Path $dst -Force | Out-Null
robocopy $src $dst /E /NFL /NDL /NJH /NJS /NP | Out-Null
if ($LASTEXITCODE -ge 8) { throw ("copy failed, robocopy exit " + $LASTEXITCODE) }

Write-Host "== 3/4 package jar =="
$env:JAVA_HOME = $JdkHome
Push-Location $root
try {
    & ".\mvnw.cmd" -DskipTests clean package
    if ($LASTEXITCODE -ne 0) { throw "maven package failed" }
} finally {
    Pop-Location
}

Write-Host "== 4/4 export to dist =="
$jar = Join-Path $root "target\Photooo-0.0.1-SNAPSHOT.jar"
$out = Join-Path $DistDir "PhotoAlbum"
New-Item -ItemType Directory -Path $out -Force | Out-Null
Copy-Item $jar (Join-Path $out "Photooo.jar") -Force
$sizeMb = [math]::Round((Get-Item $jar).Length / 1MB, 0)
Write-Host ("done: " + (Join-Path $out "Photooo.jar") + "  " + $sizeMb + " MB")
