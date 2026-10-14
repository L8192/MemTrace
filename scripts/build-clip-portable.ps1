# 构建 CLIP 服务便携运行目录（方案 A：自带精简 Python，目标机无需安装 Python）
# 用法：powershell -ExecutionPolicy Bypass -File scripts\build-clip-portable.ps1
#   可选参数：-SkipDeps 跳过 pip 安装（复用上次的依赖目录）；-SkipModel 跳过模型复制（模型 718MB，重建时省时间）
param(
    [string]$Dest = "d:\MyProject\Photooo\dist\PhotoAlbum\clip",
    [string]$BasePython = "C:\Users\Lenovo\AppData\Local\Programs\Python\Python311",
    [string]$ClipSource = "D:\MyProject\clip-service",
    [switch]$SkipDeps,
    [switch]$SkipModel
)

$ErrorActionPreference = "Continue"

# robocopy 能处理超过 260 字符的深路径（Copy-Item 不行，torch 的超长路径会失败）
function Copy-Dir {
    param([string]$src, [string]$dst, [string[]]$xd = @())
    if ($xd.Count -gt 0) {
        robocopy $src $dst /E /NFL /NDL /NJH /NJS /NP /XD $xd | Out-Null
    } else {
        robocopy $src $dst /E /NFL /NDL /NJH /NJS /NP | Out-Null
    }
    if ($LASTEXITCODE -ge 8) { Write-Warning "robocopy exit $LASTEXITCODE : $src -> $dst" }
}

$pyDest = Join-Path $Dest "runtime\python"
$spDest = Join-Path $pyDest "Lib\site-packages"

Write-Host "== 1/5 clean dest =="
if (Test-Path $Dest) { Remove-Item $Dest -Recurse -Force }
New-Item -ItemType Directory -Path $spDest -Force | Out-Null

Write-Host "== 2/5 copy python interpreter (without site-packages) =="
Copy-Dir $BasePython $pyDest @("$BasePython\Lib\site-packages")
# 删掉运行用不到的部分
foreach ($j in @("Lib\site-packages", "Lib\test", "Lib\idlelib", "Lib\tkinter", "Lib\ensurepip",
                 "Lib\lib2to3", "Lib\venv", "tcl", "Tools", "Doc", "include", "share")) {
    $p = Join-Path $pyDest $j
    if (Test-Path $p) { Remove-Item $p -Recurse -Force -ErrorAction SilentlyContinue }
}
New-Item -ItemType Directory -Path $spDest -Force | Out-Null

if (-not $SkipDeps) {
    Write-Host "== 3/5 pip install dependency closure (network required) =="
    # 用 pip 解析依赖闭包，比手工白名单可靠（漏一个包就会启动失败）
    & (Join-Path $pyDest "python.exe") -m pip install --no-cache-dir --disable-pip-version-check `
        --index-url https://pypi.tuna.tsinghua.edu.cn/simple `
        --target $spDest -r (Join-Path $ClipSource "requirements.txt") 2>&1 |
        Select-Object -Last 6
    if (-not (Test-Path (Join-Path $spDest "torch"))) { throw "pip 安装失败：缺少 torch" }
} else {
    Write-Host "== 3/5 skip dependency install =="
}

Write-Host "== 4/5 copy service code =="
Copy-Item (Join-Path $ClipSource "main.py") $Dest -Force
Copy-Item (Join-Path $ClipSource "requirements.txt") $Dest -Force

if (-not $SkipModel) {
    Write-Host "== 5/5 copy model (718 MB) =="
    $modelDest = Join-Path $Dest "models\chinese-clip-vit-base-patch16"
    New-Item -ItemType Directory -Path $modelDest -Force | Out-Null
    Copy-Dir (Join-Path $ClipSource "models\chinese-clip-vit-base-patch16") $modelDest `
        @("$ClipSource\models\chinese-clip-vit-base-patch16\.cache")
} else {
    Write-Host "== 5/5 skip model copy =="
}

$runBat = @'
@echo off
setlocal
cd /d "%~dp0"
set PYTHONHOME=
set PYTHONPATH=
set PYTHONNOUSERSITE=1
if "%CLIP_THREADS%"=="" set CLIP_THREADS=4
if "%CLIP_PORT%"=="" set CLIP_PORT=8000
"%~dp0runtime\python\python.exe" -s -m uvicorn main:app --host 127.0.0.1 --port %CLIP_PORT% > "%~dp0run.log" 2>&1
'@
Set-Content -Path (Join-Path $Dest "run.bat") -Value $runBat -Encoding ASCII

$size = (Get-ChildItem $Dest -Recurse -File | Measure-Object Length -Sum).Sum
$modelSize = (Get-ChildItem (Join-Path $Dest "models") -Recurse -File -ErrorAction SilentlyContinue | Measure-Object Length -Sum).Sum
$runtimeSize = (Get-ChildItem (Join-Path $Dest "runtime") -Recurse -File | Measure-Object Length -Sum).Sum
Write-Host ""
Write-Host ("done: " + $Dest)
Write-Host ("  total   {0,7:N0} MB" -f ($size / 1MB))
Write-Host ("  runtime {0,7:N0} MB" -f ($runtimeSize / 1MB))
Write-Host ("  model   {0,7:N0} MB" -f ($modelSize / 1MB))
