<#
.SYNOPSIS
    Checks 16 KB (0x4000) ELF LOAD segment alignment for Android 16 native libraries.
.DESCRIPTION
    Scans .so files in a directory or inside an APK archive using llvm-readelf.exe
    from the Android NDK (or readelf on PATH). Fails with exit code 1 if any
    64-bit arm64-v8a / x86_64 LOAD segment alignment is less than 16384 (0x4000).
.PARAMETER TargetPath
    Path to an .apk file or a directory containing .so files.
.PARAMETER ReadElfPath
    Optional explicit path to llvm-readelf.exe.
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$TargetPath,
    [string]$ReadElfPath = ""
)

$ErrorActionPreference = "Stop"

if (-not (Test-Path $TargetPath)) {
    throw "Target path not found: $TargetPath"
}

if (-not $ReadElfPath) {
    $sdkRoots = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, "$env:LOCALAPPDATA\Android\Sdk") | Where-Object { $_ -and (Test-Path $_) }
    foreach ($sdk in $sdkRoots) {
        $found = Get-ChildItem -Path (Join-Path $sdk "ndk") -Filter "llvm-readelf.exe" -Recurse -ErrorAction SilentlyContinue |
            Sort-Object FullName -Descending | Select-Object -First 1
        if ($found) { $ReadElfPath = $found.FullName; break }
    }
    if (-not $ReadElfPath) {
        $cmd = Get-Command llvm-readelf, readelf -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($cmd) { $ReadElfPath = $cmd.Source }
    }
}

if (-not $ReadElfPath) {
    throw "llvm-readelf.exe not found. Install Android NDK r28+/r29 or pass -ReadElfPath."
}

$tempDir = $null
try {
    $scanRoot = $TargetPath
    if ((Get-Item $TargetPath).Extension -eq ".apk") {
        $tempDir = Join-Path ([System.IO.Path]::GetTempPath()) ("nova_elf_" + [guid]::NewGuid().ToString("N"))
        New-Item -ItemType Directory -Path $tempDir -Force | Out-Null
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        [System.IO.Compression.ZipFile]::ExtractToDirectory((Resolve-Path $TargetPath).Path, $tempDir)
        $scanRoot = $tempDir
    }

    $soFiles = Get-ChildItem -Path $scanRoot -Filter "*.so" -Recurse
    if (-not $soFiles) {
        Write-Host "No .so files found in $TargetPath" -ForegroundColor Yellow
        exit 0
    }

    $failures = 0
    foreach ($so in $soFiles) {
        $out = & $ReadElfPath -l $so.FullName 2>&1
        $loadLines = $out | Select-String -Pattern "^\s*LOAD\s+"
        $minAlign = [int64]::MaxValue
        foreach ($line in $loadLines) {
            if ($line.Line -match "(0x[0-9a-fA-F]+)\s*$") {
                $align = [Convert]::ToInt64($Matches[1], 16)
                if ($align -lt $minAlign) { $minAlign = $align }
            }
        }
        $rel = $so.FullName.Substring($scanRoot.Length).TrimStart('\', '/')
        if ($minAlign -eq [int64]::MaxValue) {
            Write-Host "[WARN] $rel : no LOAD segments parsed" -ForegroundColor Yellow
        } elseif ($minAlign -ge 16384) {
            Write-Host "[PASS] $rel : min LOAD align = 0x$($minAlign.ToString('x')) ($minAlign bytes)" -ForegroundColor Green
        } else {
            Write-Host "[FAIL] $rel : min LOAD align = 0x$($minAlign.ToString('x')) ($minAlign bytes) < 16384!" -ForegroundColor Red
            $failures++
        }
    }

    if ($failures -gt 0) {
        Write-Host "FAILED: $failures native library/libraries are not 16 KB aligned." -ForegroundColor Red
        exit 1
    }
    Write-Host "ALL CLEAR: $($soFiles.Count) native library/libraries meet 16 KB alignment." -ForegroundColor Green
    exit 0
} finally {
    if ($tempDir -and (Test-Path $tempDir)) {
        Remove-Item -Path $tempDir -Recurse -Force -ErrorAction SilentlyContinue
    }
}
