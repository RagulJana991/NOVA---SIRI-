"""Run Nova's synthetic four-thread timing matrix on one connected Android phone."""
import argparse
import json
import math
import os
from pathlib import Path
import re
import shutil
import statistics
import subprocess
import time
import zipfile

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "com.nova.assistant"
VARIANTS = ("arm0", "arm1", "arm2", "arm3")
FIELDS = ("inference_ms", "encoder_ms", "decoder_ms", "cpu_pct", "pss_kib", "rss_kib", "swap_kib")
REQUIRED = ({"fphp", "asimdhp", "atomics", "crc32"}, {"asimddp"}, {"i8mm"})


def preflight(variant, cpuinfo):
    """Conservative precheck on every reported core. Native hwcaps are still required."""
    required = set().union(*REQUIRED[:VARIANTS.index(variant)])
    cores = [set(s.split()) for s in re.findall(r"^Features\s*:\s*(.*)$", cpuinfo, re.M)]
    common = set.intersection(*cores) if cores else set()
    if required - common:
        raise ValueError(f"{variant}: missing CPU flags {sorted(required - common)}")


def parse(line, variant, count):
    protocol, label, before, after, data = line.strip().split("|")
    if protocol != "v1" or label != variant:
        raise ValueError("Fixture or native variant mismatch")
    rows = []
    for item in data.split(";"):
        values = list(map(float, item.split(",")))
        if len(values) != len(FIELDS) or not all(map(math.isfinite, values)):
            raise ValueError("Malformed measurement")
        if min(values[:2]) <= 0 or values[2] < 0 or any(v < 0 and v != -1 for v in values[3:]):
            raise ValueError("Invalid or missing inference timings")
        rows.append(dict(zip(FIELDS, (None if v == -1 else v for v in values))))
    if len(rows) != count:
        raise ValueError(f"Expected {count} measured runs, got {len(rows)}")
    return dict(variant=label, thermal=[int(before), int(after)], trials=rows)


def summary(result):
    rows = result["trials"]
    times = sorted(row["inference_ms"] for row in rows)
    return dict(median_ms=statistics.median(times), mean_ms=statistics.mean(times),
                p95_ms=times[math.ceil(.95 * len(times)) - 1] if len(times) >= 30 else None,
                encoder_median_ms=statistics.median(row["encoder_ms"] for row in rows))


def report(results):
    base = summary(results[0])
    print("Build  Median ms  Encoder ms   P95 ms   Median reduction   Thermal")
    for result in results:
        metrics = summary(result)
        reduction = 100 * (1 - metrics["median_ms"] / base["median_ms"])
        p95 = metrics["p95_ms"] or "n/a"
        print(f"{result['variant']} {metrics['median_ms']:10.1f} {metrics['encoder_median_ms']:11.1f}"
              f" {p95!s:>8} {reduction:16.1f}%   {result['thermal']}")
    if any(r["thermal"] != [0, 0] for r in results):
        print("Thermal status changed, elevated or unavailable. Repeat after cooling.")


def adb(*args):
    return subprocess.check_output(["adb", *args], text=True, encoding="utf-8", errors="replace").strip()


def build(variant, folder):
    wrapper = "gradlew.bat" if os.name == "nt" else "gradlew"
    subprocess.run([str(ROOT / wrapper), ":app:assembleProfileableR8", "-PnovaArmVariant=" + variant],
                   cwd=ROOT, check=True)
    apk = ROOT / "app/build/outputs/apk/profileableR8/app-profileableR8.apk"
    with zipfile.ZipFile(apk) as z:
        binary = z.read("lib/arm64-v8a/libnova_whisper.so")
        if ("ARM-" + variant[-1] + " (").encode() not in binary:
            raise ValueError("Native label missing. Check Gradle and CMake caches.")
    dest = folder / (variant + ".apk")
    shutil.copyfile(apk, dest)
    return dest


def measure(variant, apk, user, count):
    if adb("shell", "am", "get-current-user") != user:
        raise ValueError("Android user changed")
    if adb("shell", "settings", "get", "global", "airplane_mode_on") != "1":
        raise ValueError("Enable airplane mode and disable Wi-Fi manually before testing")
    print(f"Installing {variant} for Android user {user}.")
    adb("install", "-r", "--user", user, str(apk))
    adb("shell", "am", "start", "-W", "--user", user, "-n", PACKAGE + "/.MainActivity")
    input("Initialize Native Engine and load multilingual Base. Press Enter BEFORE starting the fixture. ")
    pid = adb("shell", "pidof", PACKAGE)
    if not pid.isdigit():
        raise ValueError("Expected one active Nova process. Close other profiles and retry.")
    uid = adb("shell", "ps", "-p", pid, "-o", "USER").splitlines()[-1].strip()
    if not uid.startswith("u" + user + "_"):
        raise ValueError("Nova belongs to a different Android user")

    def records():
        return adb("logcat", "-d", "-v", "epoch", "--pid=" + pid, "NovaArm4T:I", "*:S").splitlines()

    old = set(records())
    input(f"Run Fixture 4T (1w+{count}m). Wait for Complete, then press Enter. ")
    if adb("shell", "pidof", PACKAGE) != pid or adb("shell", "am", "get-current-user") != user:
        raise ValueError("Process or user changed during the test")
    lines = [line.split("v1|", 1)[1] for line in records() if line not in old and "v1|" in line]
    if len(lines) != 1:
        raise ValueError("Expected one new NovaArm4T result. Check benchmark completion and logcat access.")
    return parse("v1|" + lines[0], variant, count)


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("variants", nargs="+", choices=VARIANTS, help="Start with arm0")
    cli.add_argument("--runs", type=int, choices=(5, 30), default=5)
    cli.add_argument("--build-only", action="store_true")
    args = cli.parse_args()
    if args.variants[0] != "arm0" or len(set(args.variants)) != len(args.variants):
        cli.error("Start with arm0 and list each variant once")
    folder = ROOT / "build" / ("arm-" + time.strftime("%Y%m%d-%H%M%S"))
    folder.mkdir(parents=True)
    print("Output:", folder)
    apks = {v: build(v, folder) for v in args.variants}
    if args.build_only:
        return
    user = adb("shell", "am", "get-current-user")
    if not user.isdigit():
        raise ValueError("Could not identify active Android user")
    cpuinfo = adb("shell", "cat", "/proc/cpuinfo")
    for v in args.variants:
        preflight(v, cpuinfo)
    results = []
    for v, apk in apks.items():
        result = measure(v, apk, user, args.runs)
        results.append(result)
        (folder / (v + ".json")).write_text(json.dumps(result, indent=2), encoding="utf-8")
        report(results)
    print("Timing only. Restore the portable build with adb install -r --user", user, folder / "arm0.apk")


if __name__ == "__main__":
    main()
