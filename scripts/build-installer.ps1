# Build a Windows installer (app-image + setup scripts).
# Usage: powershell -ExecutionPolicy Bypass -File scripts\build-installer.ps1
#
# Why not jpackage --type exe: the bundled WiX light.exe fails (exit 103) on this
# payload (~1.7 GB, 18k files). Instead we ship a jpackage app-image plus an
# installer that copies it into place and creates shortcuts.
#
# NOTE: keep this file ASCII-only (PowerShell 5.1 reads .ps1 as codepage 936).
param(
    [string]$Name = "MemTrace",
    [string]$Version = "1.0.0",
    [string]$DistDir = "d:\MyProject\Photooo\dist",
    [string]$StageDir = "C:\Users\Lenovo\.cache\photoalbum-pkg\input",
    [string]$WorkDir = "C:\Users\Lenovo\.cache\photoalbum-pkg",
    [string]$JdkHome = "C:\Users\Lenovo\.jdks\corretto-21.0.3",
    [string]$OutDir = "d:\MyProject\Photooo\dist\installer",
    [switch]$SkipStage
)

$ErrorActionPreference = "Stop"
$appDir = Join-Path $DistDir "PhotoAlbum"

if (-not $SkipStage) {
    Write-Host "== stage input (jar + clip, pruning build-only files) =="
    if (Test-Path $StageDir) { Remove-Item $StageDir -Recurse -Force }
    New-Item -ItemType Directory -Path $StageDir -Force | Out-Null
    Copy-Item (Join-Path $appDir "Photooo.jar") $StageDir -Force
    robocopy (Join-Path $appDir "clip") (Join-Path $StageDir "clip") /E /MT:8 /NFL /NDL /NJH /NJS /NP /XF run.log | Out-Null
    if ($LASTEXITCODE -ge 8) { throw ("clip copy failed, robocopy exit " + $LASTEXITCODE) }

    $py = Join-Path $StageDir "clip\runtime\python"
    foreach ($rel in @("Lib\site-packages\torch\include","Lib\site-packages\torch\test","Lib\test",
                       "Lib\idlelib","Lib\tkinter","Lib\turtledemo","Lib\ensurepip","Lib\lib2to3","Scripts")) {
        $p = Join-Path $py $rel
        if (Test-Path $p) { Remove-Item $p -Recurse -Force }
    }
    Get-ChildItem (Join-Path $py "Lib\site-packages") -Recurse -Include *.lib,*.pdb,*.a -File -ErrorAction SilentlyContinue |
        Remove-Item -Force -ErrorAction SilentlyContinue
}

Write-Host "== build app-image =="
$imageRoot = Join-Path $WorkDir "image"
New-Item -ItemType Directory -Path $imageRoot -Force | Out-Null
if (Test-Path (Join-Path $imageRoot $Name)) { Remove-Item (Join-Path $imageRoot $Name) -Recurse -Force }

& (Join-Path $JdkHome "bin\jpackage.exe") `
    --type app-image `
    --name $Name `
    --app-version $Version `
    --vendor "MemTrace" `
    --description "MemTrace - local AI photo album" `
    --win-console `
    --input $StageDir `
    --main-jar "Photooo.jar" `
    --main-class "org.springframework.boot.loader.launch.JarLauncher" `
    --runtime-image (Join-Path $appDir "runtime") `
    --java-options "-Dfile.encoding=UTF-8" `
    --java-options "-Dsun.stdout.encoding=UTF-8" `
    --java-options "-Dsun.stderr.encoding=UTF-8" `
    --java-options "-Dclip.auto-start=true" `
    --java-options "-Dphoto.installed=true" `
    --java-options "-Dphoto.open-browser=true" `
    --java-options '-Dphoto.app-dir=$APPDIR' `
    --dest $imageRoot

if ($LASTEXITCODE -ne 0) { throw ("jpackage failed, exit " + $LASTEXITCODE) }

Write-Host "== assemble installer folder =="
New-Item -ItemType Directory -Path $OutDir -Force | Out-Null
$payload = Join-Path $OutDir "payload"
if (Test-Path $payload) { Remove-Item $payload -Recurse -Force }
robocopy (Join-Path $imageRoot $Name) $payload /E /MT:8 /NFL /NDL /NJH /NJS /NP | Out-Null
if ($LASTEXITCODE -ge 8) { throw ("payload copy failed, robocopy exit " + $LASTEXITCODE) }

Copy-Item (Join-Path $PSScriptRoot "launcher\install.bat.txt") (Join-Path $OutDir "install.bat") -Force
Copy-Item (Join-Path $PSScriptRoot "launcher\uninstall.bat.txt") (Join-Path $OutDir "uninstall.bat") -Force

# Launcher that starts CLIP first, then the app. Shortcuts point at this file:
# starting python from Java inherits an environment that breaks torch DLL loading.
$payloadLauncher = Join-Path $payload "Start-MemTrace.bat"
Copy-Item (Join-Path $PSScriptRoot "launcher\start-memtrace.bat.txt") $payloadLauncher -Force

# Helper used by Start-MemTrace.bat to launch CLIP and the app without windows.
$payloadVbs = Join-Path $payload "hide-run.vbs"
Copy-Item (Join-Path $PSScriptRoot "launcher\hide-run.vbs.txt") $payloadVbs -Force

# Batch files must be GBK + CRLF for cmd.exe on Chinese Windows.
$gbk = [Text.Encoding]::GetEncoding(936)
foreach ($bat in @((Join-Path $OutDir "install.bat"), (Join-Path $OutDir "uninstall.bat"), $payloadLauncher)) {
    $p = $bat
    $t = [IO.File]::ReadAllText($p, [Text.Encoding]::UTF8) -replace "`r`n","`n" -replace "`n","`r`n"
    [IO.File]::WriteAllText($p, $t, $gbk)
}
$t = [IO.File]::ReadAllText($payloadVbs, [Text.Encoding]::UTF8) -replace "`r`n","`n" -replace "`n","`r`n"
[IO.File]::WriteAllText($payloadVbs, $t, (New-Object Text.ASCIIEncoding))

$sizeMb = [math]::Round((Get-ChildItem $OutDir -Recurse -File | Measure-Object Length -Sum).Sum / 1MB, 0)
Write-Host ("done: " + $OutDir + "  " + $sizeMb + " MB")
Write-Host ("run install.bat in that folder to install, or zip the folder to distribute")
