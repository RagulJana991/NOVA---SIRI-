<#
.SYNOPSIS
    Verifies Project Nova Phase 0 toolchain requirements on Windows.
.DESCRIPTION
    Checks Android Studio, JDK/JBR, environment variables, Android SDK 36,
    Build-Tools 36.0.0, NDK, CMake, Platform-Tools (adb), cmdline-tools, Git,
    and connected Android devices. Read-only; makes no system changes.
.PARAMETER SdkPath
    Optional explicit Android SDK path if ANDROID_HOME/ANDROID_SDK_ROOT are unset.
#>
[CmdletBinding()]
param(
    [string]$SdkPath = ""
)

$ErrorActionPreference = "Continue"
$passed = 0
$failed = 0
$warned = 0

function Write-Check {
    param([string]$Status, [string]$Label, [string]$Detail)
    switch ($Status) {
        "PASS" { $script:passed++; Write-Host "[PASS] $Label : $Detail" -ForegroundColor Green }
        "WARN" { $script:warned++; Write-Host "[WARN] $Label : $Detail" -ForegroundColor Yellow }
        "FAIL" { $script:failed++; Write-Host "[FAIL] $Label : $Detail" -ForegroundColor Red }
    }
}

Write-Host "=== Project Nova Phase 0 Environment Audit ===" -ForegroundColor Cyan

# 1. Android Studio & JBR
$studioDir = "C:\Program Files\Android\Android Studio"
$studioBuild = Join-Path $studioDir "build.txt"
if (Test-Path $studioBuild) {
    $ver = (Get-Content $studioBuild -ErrorAction SilentlyContinue | Select-Object -First 1)
    Write-Check "PASS" "Android Studio" "$studioDir ($ver)"
} else {
    Write-Check "WARN" "Android Studio" "Not found at $studioDir"
}

$javaExe = $null
if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME "bin\java.exe"))) {
    $javaExe = Join-Path $env:JAVA_HOME "bin\java.exe"
    Write-Check "PASS" "JAVA_HOME" "$env:JAVA_HOME"
} elseif (Test-Path (Join-Path $studioDir "jbr\bin\java.exe")) {
    $javaExe = Join-Path $studioDir "jbr\bin\java.exe"
    Write-Check "WARN" "JAVA_HOME" "Unset (Android Studio bundled JBR available at $studioDir\jbr)"
} else {
    $cmdJava = Get-Command java -ErrorAction SilentlyContinue
    if ($cmdJava) {
        $javaExe = $cmdJava.Source
        Write-Check "WARN" "JAVA_HOME" "Unset (using PATH java: $javaExe)"
    } else {
        Write-Check "FAIL" "Java / JDK" "Neither JAVA_HOME nor java.exe found"
    }
}

if ($javaExe) {
    $jVer = (& $javaExe -version 2>&1 | Select-Object -First 1)
    Write-Check "PASS" "Java Version" "$jVer"
}

# 2. Resolve Android SDK
$resolvedSdk = $null
$candidates = @(
    $SdkPath,
    $env:ANDROID_HOME,
    $env:ANDROID_SDK_ROOT,
    (Join-Path $env:LOCALAPPDATA "Android\Sdk"),
    "C:\Android\Sdk",
    "C:\Android"
) | Where-Object { $_ -and $_.Trim() -ne "" }

foreach ($c in $candidates) {
    if (Test-Path $c) {
        $resolvedSdk = $c
        break
    }
}

if (-not $env:ANDROID_HOME -and -not $env:ANDROID_SDK_ROOT) {
    Write-Check "WARN" "ANDROID_HOME" "Unset (set to your Android SDK path for CLI builds)"
} else {
    Write-Check "PASS" "ANDROID_HOME / SDK_ROOT" "ANDROID_HOME='$env:ANDROID_HOME' ANDROID_SDK_ROOT='$env:ANDROID_SDK_ROOT'"
}

if ($resolvedSdk) {
    Write-Check "PASS" "Android SDK Dir" "$resolvedSdk"

    # Platform API 36
    $api36 = Join-Path $resolvedSdk "platforms\android-36"
    if (Test-Path $api36) {
        Write-Check "PASS" "Platform API 36" "$api36"
    } else {
        Write-Check "FAIL" "Platform API 36" "Missing at $api36"
    }

    # Build-Tools
    $btDir = Join-Path $resolvedSdk "build-tools"
    if (Test-Path $btDir) {
        $btVersions = (Get-ChildItem $btDir -Directory | Select-Object -ExpandProperty Name) -join ", "
        if (Test-Path (Join-Path $btDir "36.0.0")) {
            Write-Check "PASS" "Build-Tools 36.0.0" "Installed ($btVersions)"
        } else {
            Write-Check "WARN" "Build-Tools" "36.0.0 not found; installed: $btVersions"
        }
    } else {
        Write-Check "FAIL" "Build-Tools" "Missing directory $btDir"
    }

    # NDK (prefer r28/r29 for 16 KB page alignment)
    $ndkDir = Join-Path $resolvedSdk "ndk"
    if (Test-Path $ndkDir) {
        $ndkVersions = Get-ChildItem $ndkDir -Directory | Select-Object -ExpandProperty Name
        if ($ndkVersions) {
            $hasModern = $ndkVersions | Where-Object { $_ -match "^(28|29|30)\." }
            if ($hasModern) {
                Write-Check "PASS" "Android NDK" "Installed: $($ndkVersions -join ', ')"
            } else {
                Write-Check "WARN" "Android NDK" "Installed ($($ndkVersions -join ', ')); recommend r28+/r29 for 16 KB page alignment"
            }
        } else {
            Write-Check "FAIL" "Android NDK" "No NDK versions found inside $ndkDir"
        }
    } else {
        Write-Check "FAIL" "Android NDK" "Missing directory $ndkDir"
    }

    # CMake
    $cmakeDir = Join-Path $resolvedSdk "cmake"
    if (Test-Path $cmakeDir) {
        $cmakeVersions = (Get-ChildItem $cmakeDir -Directory | Select-Object -ExpandProperty Name) -join ", "
        if ($cmakeVersions) {
            Write-Check "PASS" "SDK CMake" "Installed: $cmakeVersions"
        } else {
            Write-Check "FAIL" "SDK CMake" "No versions found inside $cmakeDir"
        }
    } else {
        Write-Check "FAIL" "SDK CMake" "Missing directory $cmakeDir"
    }

    # Platform-Tools (adb)
    $adbExe = Join-Path $resolvedSdk "platform-tools\adb.exe"
    if (Test-Path $adbExe) {
        $adbVer = (& $adbExe version 2>&1 | Select-Object -First 1)
        Write-Check "PASS" "adb (Platform-Tools)" "$adbVer ($adbExe)"
        $devices = (& $adbExe devices 2>&1 | Select-String -Pattern "\t(device|unauthorized|offline)$")
        if ($devices) {
            Write-Check "PASS" "Connected Devices" ($devices -join " | ")
        } else {
            Write-Check "WARN" "Connected Devices" "No devices attached over adb"
        }
    } else {
        Write-Check "FAIL" "adb (Platform-Tools)" "Missing at $adbExe"
    }

    # cmdline-tools
    $sdkMgr = Join-Path $resolvedSdk "cmdline-tools\latest\bin\sdkmanager.bat"
    if (Test-Path $sdkMgr) {
        Write-Check "PASS" "cmdline-tools" "$sdkMgr"
    } else {
        Write-Check "WARN" "cmdline-tools" "Missing at $sdkMgr (optional if using Android Studio SDK Manager)"
    }
} else {
    Write-Check "FAIL" "Android SDK Dir" "Not found. Pass -SdkPath '<path>' or install via Android Studio SDK Manager."
}

# 3. Git & Gradle
$gitCmd = Get-Command git -ErrorAction SilentlyContinue
if ($gitCmd) {
    $gitVer = (& $gitCmd.Source --version 2>&1)
    Write-Check "PASS" "Git" "$gitVer"
} else {
    Write-Check "WARN" "Git" "Not found on PATH (recommended for version control)"
}

$gradleCmd = Get-Command gradle -ErrorAction SilentlyContinue
if ($gradleCmd) {
    Write-Check "PASS" "Global Gradle" "$($gradleCmd.Source)"
} else {
    Write-Check "WARN" "Global Gradle" "Not on PATH (acceptable once project uses ./gradlew wrapper)"
}

# 4. Required Project Docs
$root = Split-Path -Parent $PSScriptRoot
foreach ($doc in @("AGENTS.md", "docs\Nova_Requirements_v1.md")) {
    $full = Join-Path $root $doc
    if (Test-Path $full) {
        Write-Check "PASS" "Doc: $doc" "Present"
    } else {
        Write-Check "FAIL" "Doc: $doc" "Missing at $full"
    }
}

Write-Host ""
Write-Host "Summary: $passed PASS, $warned WARN, $failed FAIL" -ForegroundColor Cyan
if ($failed -gt 0) {
    exit 1
}
exit 0
