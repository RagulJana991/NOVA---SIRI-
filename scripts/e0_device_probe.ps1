<#
.SYNOPSIS
    Runs Project Nova Experiment E0 (read-only physical device baseline probe).
.DESCRIPTION
    Collects non-sensitive hardware, OS, memory, page-size, CPU feature, storage,
    and OriginOS/vivo properties over adb and writes a Markdown baseline report
    to docs/benchmarks/E0_device_baseline.md. Makes zero changes to the device
    and initiates no calls or SMS.
.PARAMETER AdbPath
    Optional explicit path to adb.exe.
.PARAMETER Serial
    Optional adb device serial if multiple devices are attached.
.PARAMETER OutputFile
    Output Markdown report path.
#>
[CmdletBinding()]
param(
    [string]$AdbPath = "",
    [string]$Serial = "",
    [string]$OutputFile = ""
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
if (-not $OutputFile) {
    $OutputFile = Join-Path $root "docs\benchmarks\E0_device_baseline.md"
}

if (-not $AdbPath) {
    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) {
        $AdbPath = $cmd.Source
    } elseif ($env:ANDROID_HOME -and (Test-Path "$env:ANDROID_HOME\platform-tools\adb.exe")) {
        $AdbPath = "$env:ANDROID_HOME\platform-tools\adb.exe"
    } elseif (Test-Path "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe") {
        $AdbPath = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
    } else {
        throw "adb.exe not found. Pass -AdbPath or set ANDROID_HOME."
    }
}

$adbArgs = @()
if ($Serial) { $adbArgs += @("-s", $Serial) }

function Invoke-AdbShell {
    param([string]$ShellCmd)
    $out = & $AdbPath @adbArgs shell $ShellCmd 2>&1
    return ($out | Out-String).Trim()
}

$state = (& $AdbPath @adbArgs get-state 2>&1 | Out-String).Trim()
if ($state -ne "device") {
    throw "No authorized adb device ready (state: '$state'). Enable USB debugging and authorize this PC."
}

$timestamp = (Get-Date).ToString("yyyy-MM-dd HH:mm:ss zzz")
$props = @(
    @{ Name = "Manufacturer"; Key = "ro.product.manufacturer" },
    @{ Name = "Brand"; Key = "ro.product.brand" },
    @{ Name = "Model"; Key = "ro.product.model" },
    @{ Name = "Device"; Key = "ro.product.device" },
    @{ Name = "Android Release"; Key = "ro.build.version.release" },
    @{ Name = "SDK / API Level"; Key = "ro.build.version.sdk" },
    @{ Name = "Security Patch"; Key = "ro.build.version.security_patch" },
    @{ Name = "Build Display ID"; Key = "ro.build.display.id" },
    @{ Name = "SoC / Platform"; Key = "ro.board.platform" },
    @{ Name = "SoC Manufacturer"; Key = "ro.soc.manufacturer" },
    @{ Name = "SoC Model"; Key = "ro.soc.model" },
    @{ Name = "CPU ABI List"; Key = "ro.product.cpu.abilist" },
    @{ Name = "vivo OS Name"; Key = "ro.vivo.os.name" },
    @{ Name = "vivo OS Version"; Key = "ro.vivo.os.version" },
    @{ Name = "OriginOS / Funtouch Display"; Key = "ro.vivo.os.build.display.id" }
)

$propRows = foreach ($p in $props) {
    $val = Invoke-AdbShell "getprop $($p.Key)"
    if (-not $val) { $val = "(empty)" }
    "| $($p.Name) | ``$($p.Key)`` | ``$val`` |"
}

$pageSize = Invoke-AdbShell "getconf PAGE_SIZE"
$kernel = Invoke-AdbShell "uname -a"
$meminfo = Invoke-AdbShell "grep -E '^(MemTotal|MemFree|MemAvailable|SwapTotal|SwapFree|Cached|Buffers):' /proc/meminfo"
$cpuCount = Invoke-AdbShell "nproc"
$cpuFeatures = Invoke-AdbShell "grep -m1 '^Features' /proc/cpuinfo"
$cpuMaxFreq = Invoke-AdbShell "for f in /sys/devices/system/cpu/cpu*/cpufreq/cpuinfo_max_freq; do echo `$f=`$(cat `$f 2>/dev/null); done"
$storage = Invoke-AdbShell "df -h /data /storage/emulated/0 2>/dev/null"
$thermalTypes = Invoke-AdbShell "for z in /sys/class/thermal/thermal_zone*; do t=`$(cat `$z/type 2>/dev/null); [ -n `$t ] && echo `$(basename `$z): `$t; done | head -n 40"
$glInfo = Invoke-AdbShell "dumpsys SurfaceFlinger 2>/dev/null | grep -E 'GLES:|Vulkan' | head -n 10"
$powerPolicy = Invoke-AdbShell "settings get global low_power"

$md = @"
# Experiment E0 — Physical Device Baseline Report

**Captured:** $timestamp  
**Mode:** Read-only ``adb`` probe (no device modifications, no calls/SMS)

## 1. Device & OS Properties

| Property | Key | Value |
| --- | --- | --- |
$($propRows -join "`n")
| Kernel Page Size | ``getconf PAGE_SIZE`` | ``$pageSize`` |
| Logical CPU Cores | ``nproc`` | ``$cpuCount`` |
| Low Power Mode | ``settings get global low_power`` | ``$powerPolicy`` |

## 2. Kernel

``````text
$kernel
``````

## 3. Memory & Swap (Physical vs Swap/zRAM)

``````text
$meminfo
``````

## 4. CPU Features & Max Frequencies

``````text
$cpuFeatures

$cpuMaxFreq
``````

## 5. Graphics / Vulkan Summary

``````text
$glInfo
``````

## 6. Storage (/data & Shared Storage)

``````text
$storage
``````

## 7. Thermal Zones (first 40)

``````text
$thermalTypes
``````

## 8. Checklist After Running E0

- [ ] Confirm physical RAM matches **8 GB** target (do not count OEM virtual extended RAM).
- [ ] Confirm kernel page size (`4096` vs `16384`) — still build all native libs for **16 KB** alignment.
- [ ] Confirm ARMv8/v9 SIMD flags (`asimddp` / `dotprod`, `i8mm`, `fp16`, `asimdhp`, `sve`) for `llama.cpp` / `sherpa-onnx` CMake flags.
- [ ] Verify free storage is `>= 10 GB` for dev models, logs, and test clips.
- [ ] Record exact OriginOS 6 background whitelist menu names on this build for Experiment E6.
"@

$outDir = Split-Path -Parent $OutputFile
if (-not (Test-Path $outDir)) {
    New-Item -ItemType Directory -Path $outDir -Force | Out-Null
}
Set-Content -Path $OutputFile -Value $md -Encoding UTF8
Write-Host "Wrote E0 baseline report to: $OutputFile" -ForegroundColor Green
