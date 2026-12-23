"""Measure only Mini Flux's actual surface presentations on a connected Android device."""
import argparse
import json
import math
from pathlib import Path
import re
import shlex
import subprocess
import time


def summarize(ordered):
    gaps = [(b - a) / 1e6 for a, b in zip(ordered, ordered[1:])]
    gaps.sort()
    if not gaps or ordered[-1] - ordered[0] < 59e9:
        raise RuntimeError("Need at least 59 seconds of presentations in each run")
    return {
        "intervals": len(gaps),
        "fps": round(1000 * len(gaps) / sum(gaps), 3),
        "p90_ms": round(gaps[math.ceil(len(gaps) * 0.90) - 1], 3),
        "p99_ms": round(gaps[math.ceil(len(gaps) * 0.99) - 1], 3),
        "max_ms": round(gaps[-1], 3),
        "over_25ms": sum(g > 25 for g in gaps),
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial", help="Device serial from adb devices -l")
    parser.add_argument("--out", type=Path, default=Path("build/reports/mini-flux"))
    parser.add_argument("--soak", action="store_true", help="Observe memory through ten minutes")
    args = parser.parse_args()

    def shell(command):
        return subprocess.check_output(["adb", "-s", args.serial, "shell", command],
                                       text=True, timeout=15).strip()

    output = args.out / time.strftime("%Y%m%d-%H%M%S")
    output.mkdir(parents=True)
    package = "com.timilehinaregbesola.blood.miniflux"
    print(output, flush=True)
    print(shell(f"am start -S -W --user 0 -n {package}/.MainActivity --ez benchmark true"), flush=True)
    start = time.monotonic()
    time.sleep(3)
    pid = shell(f"pidof {package}")
    if not pid.isdecimal():
        raise RuntimeError("Mini Flux did not start")
    layers = shell("dumpsys SurfaceFlinger --list").splitlines()
    names = []
    for row in layers:
        if f"SurfaceView[{package}/" in row and "(BLAST)" in row:
            names.append(row.split("{")[-1].split(" parentId=")[0].rstrip("}"))
    if len(names) != 1:
        raise RuntimeError(f"No unique Mini Flux surface found: {names}")
    layer = names[0]
    print(layer, flush=True)
    (output / "device.txt").write_text(shell(
        "getprop ro.product.model; getprop ro.build.version.sdk; getconf PAGE_SIZE; wm size"
    ) + "\n" + layer + "\n")

    def snapshot():
        logs = shell(f"logcat -d --pid={pid} -s MiniFlux:I")
        (output / "engine.txt").write_text(logs + "\n")
        memory = shell(f"dumpsys meminfo {package} | grep -E 'Native Heap:|Graphics:|TOTAL PSS'")
        with (output / "memory.txt").open("a") as stream:
            print(round(time.monotonic() - start), memory, file=stream)
        if shell(f"pidof {package}") != pid:
            raise RuntimeError("Mini Flux stopped or restarted")
        return logs

    try:
        snapshot()
        time.sleep(max(0, start + 30 - time.monotonic()))
        timestamps = []
        window = 0
        runs = []
        # The second column is actual presentation time. Sample the rolling buffer
        # often enough to see overlapping timestamps and reject holes in coverage.
        with (output / "presentations-ns.txt").open("w") as stream:
            while len(runs) < 3:
                rows = shell("dumpsys SurfaceFlinger --latency " + shlex.quote(layer))
                batch = sorted({int(fields[1]) for row in rows.splitlines()
                                if len(fields := row.split()) == 3 and fields[1].isdigit()
                                and 0 < int(fields[1]) < 2**63 - 1})
                if not batch:
                    raise RuntimeError("Presentation history unavailable")
                if timestamps and timestamps[-1] not in batch:
                    # A busy host can miss the 128-entry history. Keep completed runs
                    # and restart just the incomplete window at the next observed frame.
                    print("Incomplete presentation window discarded", flush=True)
                    stream.write("# capture gap\n")
                    timestamps = []
                    window = 0
                fresh = [t for t in batch if t > timestamps[-1]] if timestamps else batch[-1:]
                if not fresh or time.monotonic() - start > 360:
                    raise RuntimeError("Playback stopped or stalled")
                stream.writelines(f"{value}\n" for value in fresh)
                stream.flush()
                timestamps.extend(fresh)
                lower = timestamps[0] + window * 60_000_000_000
                upper = lower + 60_000_000_000
                if timestamps[-1] >= upper:
                    result = summarize([t for t in timestamps if lower <= t <= upper])
                    runs.append(result)
                    window += 1
                    print(result, flush=True)
                    (output / "runs.json").write_text(json.dumps(runs, indent=2) + "\n")
                time.sleep(0.55)
        logs = snapshot()
        if len(re.findall(r"Interval \d+ frames=", logs)) < 51:
            raise RuntimeError("The benchmark ended early. Discard these samples.")
        if args.soak:
            while time.monotonic() - start < 602:
                time.sleep(min(60, max(0, start + 602 - time.monotonic())))
                logs = snapshot()
            if "Interval 150 frames=" not in logs:
                raise RuntimeError("Benchmark did not finish 150 intervals")
            print("Ten-minute soak completed", flush=True)
        if not all(r["fps"] >= 59 and r["p90_ms"] <= 18 and r["p99_ms"] <= 34 for r in runs):
            raise SystemExit("Frame pacing target missed")
    finally:
        if package in shell("dumpsys window | grep mCurrentFocus"):
            shell(f"am start -S -W --user 0 -n {package}/.MainActivity")


if __name__ == "__main__":
    main()
