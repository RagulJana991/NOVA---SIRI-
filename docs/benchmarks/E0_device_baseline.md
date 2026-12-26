# Experiment E0 â€” Physical Device Baseline Report

**Captured:** 2026-12-26 09:07:28 +05:30  
**Mode:** Read-only `adb` probe (no device modifications, no calls/SMS)

## 1. Device & OS Properties

| Property | Key | Value |
| --- | --- | --- |
| Manufacturer | `ro.product.manufacturer` | `vivo` |
| Brand | `ro.product.brand` | `vivo` |
| Model | `ro.product.model` | `V2538` |
| Device | `ro.product.device` | `V2538` |
| Android Release | `ro.build.version.release` | `16` |
| SDK / API Level | `ro.build.version.sdk` | `36` |
| Security Patch | `ro.build.version.security_patch` | `2026-11-01` |
| Build Display ID | `ro.build.display.id` | `PD2529F_EX_A_16.0.23.1.W30` |
| SoC / Platform | `ro.board.platform` | `sun` |
| SoC Manufacturer | `ro.soc.manufacturer` | `QTI` |
| SoC Model | `ro.soc.model` | `SM7750` |
| CPU ABI List | `ro.product.cpu.abilist` | `arm64-v8a` |
| vivo OS Name | `ro.vivo.os.name` | `vos` |
| vivo OS Version | `ro.vivo.os.version` | `7.0` |
| OriginOS / Funtouch Display | `ro.vivo.os.build.display.id` | `OriginOS 6` |
| Kernel Page Size | `getconf PAGE_SIZE` | `4096` |
| Logical CPU Cores | `nproc` | `8` |
| Low Power Mode | `settings get global low_power` | `0` |

## 2. Kernel

```text
Linux localhost 6.6.127-android15-8-g9219fdbf541a-ab16467006-4k #1 SMP PREEMPT Tue Sep 29 05:28:12 UTC 2026 aarch64 Toybox
```

## 3. Memory & Swap (Physical vs Swap/zRAM)

```text
MemTotal:        7487348 kB
MemFree:          247016 kB
MemAvailable:    1736972 kB
Buffers:            1368 kB
Cached:          1530916 kB
SwapTotal:       8388604 kB
SwapFree:        3709588 kB
```

## 4. CPU Features & Max Frequencies

```text
Features	: fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm jscvt fcma lrcpc dcpop sha3 sm3 sm4 asimddp sha512 asimdfhm dit uscat ilrcpc flagm sb paca pacg dcpodp flagm2 frint i8mm bf16 dgh bti ecv afp

/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq=1843200
/sys/devices/system/cpu/cpu1/cpufreq/cpuinfo_max_freq=1843200
/sys/devices/system/cpu/cpu2/cpufreq/cpuinfo_max_freq=1843200
/sys/devices/system/cpu/cpu3/cpufreq/cpuinfo_max_freq=2400000
/sys/devices/system/cpu/cpu4/cpufreq/cpuinfo_max_freq=2400000
/sys/devices/system/cpu/cpu5/cpufreq/cpuinfo_max_freq=2400000
/sys/devices/system/cpu/cpu6/cpufreq/cpuinfo_max_freq=2400000
/sys/devices/system/cpu/cpu7/cpufreq/cpuinfo_max_freq=2803200
```

## 5. Graphics / Vulkan Summary

```text
GLES: Qualcomm, Adreno (TM) 722, OpenGL ES 3.2 V@0800.73.1 (GIT@22ea836242, If5f3cc8599, 1780462147) (Date:06/03/26)
```

## 6. Storage (/data & Shared Storage)

```text
Filesystem       Size Used Avail Use% Mounted on
/dev/block/dm-79 218G 104G  114G  48% /data/user/0
/dev/fuse        218G 104G  114G  48% /storage/emulated
```

## 7. Thermal Zones (first 40)

```text
thermal_zone0: aoss-0
thermal_zone1: cpuss-0
thermal_zone10: cpu-1-3-1
thermal_zone11: cpu-2-0-0
thermal_zone12: cpu-2-0-1
thermal_zone13: pmxr2230-bcl-lvl0
thermal_zone14: aoss-1
thermal_zone15: pmxr2230-bcl-lvl1
thermal_zone16: cpu-0-0-0
thermal_zone17: pmxr2230-bcl-lvl2
thermal_zone18: cpu-0-1-0
thermal_zone19: vbat
thermal_zone2: cpuss-1
thermal_zone20: cpu-0-2-0
thermal_zone21: pmiv010x-ibat-lvl0
thermal_zone22: nsphvx-0
thermal_zone23: pmiv010x-ibat-lvl1
thermal_zone24: nsphvx-1
thermal_zone25: pmiv010x-bcl-lvl0
thermal_zone26: nsphmx-0
thermal_zone27: pmiv010x-bcl-lvl1
thermal_zone28: nsphmx-1
thermal_zone29: pmiv010x-bcl-lvl2
thermal_zone3: cpu-1-0-0
thermal_zone30: gpuss-0
thermal_zone31: gpuss-1
thermal_zone32: video
thermal_zone33: ddr
thermal_zone34: camera-0
thermal_zone35: camera-1
thermal_zone36: aoss-2
thermal_zone37: mdmss-0
thermal_zone38: mdmss-1
thermal_zone39: mdmss-2
thermal_zone4: cpu-1-0-1
thermal_zone40: mdmss-3
thermal_zone41: socd
thermal_zone42: pmr735d_tz
thermal_zone43: sys-therm-0
thermal_zone44: ltepa_ntc
```

## 8. Checklist After Running E0

- [ ] Confirm physical RAM matches **8 GB** target (do not count OEM virtual extended RAM).
- [ ] Confirm kernel page size (4096 vs 16384) â€” still build all native libs for **16 KB** alignment.
- [ ] Confirm ARMv8/v9 SIMD flags (simddp / dotprod, i8mm, p16, simdhp, sve) for llama.cpp / sherpa-onnx CMake flags.
- [ ] Verify free storage is >= 10 GB for dev models, logs, and test clips.
- [ ] Record exact OriginOS 6 background whitelist menu names on this build for Experiment E6.
