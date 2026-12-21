# 聚合音乐（原万象点歌台）- Android APK build script
# Usage: powershell -ExecutionPolicy Bypass -File .\build_release.ps1 [-Debug] [-Offline] [-Tasks "compileDebugKotlin", ...]
# Path self-discovery: never hard-code the workspace root (目录规范 rule 7).
param(
    [switch]$Debug,
    [switch]$Offline,
    [string[]]$ExtraTasks = @()
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $root

# --- locate toolchain: walk upward looking for the .android_build_tools junction ---
$workspace = $null
$probe = Get-Item $root
while ($probe) {
    if (Test-Path (Join-Path $probe.FullName ".android_build_tools")) { $workspace = $probe.FullName; break }
    $probe = $probe.Parent
}
if (-not $workspace) { throw "找不到 .android_build_tools（应为 安卓应用\\ 下指向 开发工具链\\.android_build_tools 的 junction）" }
$bt = Join-Path $workspace ".android_build_tools"

# workspace root (holds .gradle-home / .android-sdk-home) = parent of 手机软件
$wsRoot = Split-Path -Parent (Split-Path -Parent $workspace)
$jdkDir = Get-ChildItem -Path (Join-Path $bt "jdk17") -Directory -ErrorAction SilentlyContinue | Sort-Object Name -Descending | Select-Object -First 1
$gradleDir = Get-ChildItem -Path (Join-Path $bt "gradle") -Directory -ErrorAction SilentlyContinue | Sort-Object Name -Descending | Select-Object -First 1
if (-not $jdkDir) { throw "未找到 JDK17: $bt\jdk17" }
if (-not $gradleDir) { throw "未找到 Gradle: $bt\gradle" }

$env:JAVA_HOME = $jdkDir.FullName
$env:ANDROID_HOME = Join-Path $bt "android-sdk"
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
$env:ANDROID_SDK_HOME = Join-Path $wsRoot ".android-sdk-home"
$env:ANDROID_USER_HOME = Join-Path $wsRoot ".android-sdk-home\.android"
if (-not $env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME = Join-Path $wsRoot ".gradle-home" }
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
$env:GRADLE_OPTS = "-Dfile.encoding=UTF-8"

$buildTmp = Join-Path $root ".build-tmp"
if (-not (Test-Path $buildTmp)) { New-Item -ItemType Directory -Force -Path $buildTmp | Out-Null }

$gradle = Join-Path $gradleDir.FullName "bin\gradle.bat"
if (-not (Test-Path $gradle)) { throw "gradle not found: $gradle" }

$task = "assembleRelease"
if ($Debug) { $task = "assembleDebug" }
# Gradle/JDK 临时目录：放到工作区 _cache\gradle-tmp（与 .gradle-home 同级，可写且不在系统 Temp 的受限区域），
# 构建结束后可随时删除。通过 -Djava.io.tmpdir 传给守护进程，避免中文项目路径下的临时文件问题。
$shortTmp = Join-Path $wsRoot "_cache\gradle-tmp"
if (-not (Test-Path $shortTmp)) { New-Item -ItemType Directory -Force -Path $shortTmp | Out-Null }
$gradleArgs = @("--no-daemon", "--console=plain", "-Dkotlin.compiler.execution.strategy=in-process", "-Dorg.gradle.java.home=$($env:JAVA_HOME)", "-Djava.io.tmpdir=$shortTmp")
if ($Offline) { $gradleArgs += "--offline" }
$gradleArgs += $task
if ($ExtraTasks.Count -gt 0) { $gradleArgs += $ExtraTasks }

$log = Join-Path $root "build-release.log"
# 用 cmd 直接重定向输出到日志（UTF-8 原样落盘，避免 PowerShell 管道的编码/折行问题），结束再打印最后 40 行
$argLine = ($gradleArgs | ForEach-Object { if ($_ -match '[\s]') { '"' + $_ + '"' } else { $_ } }) -join ' '
$env:GRADLE_OPTS = "-Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8"
$proc = Start-Process -FilePath "cmd.exe" -ArgumentList @("/d", "/c", "`"`"$gradle`" $argLine > `"$log`" 2>&1`"") -WorkingDirectory $root -NoNewWindow -Wait -PassThru
$gradleExit = $proc.ExitCode
if (Test-Path $log) { Get-Content -Path $log -Encoding UTF8 -Tail 40 | ForEach-Object { Write-Host $_ } }
if ($gradleExit -ne 0) { throw "Gradle failed (exit $gradleExit), see $log" }

if ($ExtraTasks.Count -gt 0) { return }

$version = (Select-String -Path (Join-Path $root "app\build.gradle") -Pattern 'versionName\s+"([^"]+)"').Matches[0].Groups[1].Value
if ($Debug) {
    $apk = Join-Path $root "app\build\outputs\apk\debug\app-debug.apk"
    $final = Join-Path $root "dist\聚合音乐-v$version-debug.apk"
} else {
    $apk = Join-Path $root "app\build\outputs\apk\release\app-release.apk"
    $final = Join-Path $root "dist\聚合音乐-v$version.apk"
}
if (-not (Test-Path $apk)) { throw "build succeeded but APK missing: $apk" }
$dist = Join-Path $root "dist"
New-Item -ItemType Directory -Force -Path $dist | Out-Null
Copy-Item -LiteralPath $apk -Destination $final -Force
$sizeMb = [math]::Round((Get-Item $final).Length / 1MB, 2)
Write-Host "APK: $final ($sizeMb MB)" -ForegroundColor Green
