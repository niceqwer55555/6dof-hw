"""Check a 15 s OpenXR cinema probe with a head turn and both rings in view."""
import csv
import math
import sys


def check(path):
    with open(path, newline="", encoding="utf-8-sig") as stream:
        rows = list(csv.DictReader(stream))
    start = next((i for i, r in enumerate(rows) if int(r["flags"]) and int(r["stage_flags"])), len(rows))
    data = rows[start:]
    if not data:
        raise ValueError("no valid head samples")
    duration = (int(data[-1]["monotonic_ns"]) - int(data[0]["monotonic_ns"])) / 1e9
    print(f"{len(data)} samples, {duration:.2f} s, skipped {start} during startup")
    errors = []
    if duration < 10 or len(data) < 100:
        errors.append("short capture")
    for prefix in ("", "stage_"):
        flags = {int(r[prefix + "flags"]) for r in data}
        points = [tuple(float(r[prefix + a + "_m"]) for a in "xyz") for r in data]
        span = max(math.dist(p, points[0]) for p in points)
        print(prefix or "local", flags, points[0], f"max displacement {span*1000:.6f} mm")
        if flags != {7} or not all(math.dist(p, points[0]) <= 1e-6 for p in points):
            errors.append(prefix + "head position or tracking flags changed")
    rotations = [tuple(float(r["q"+a]) for a in "xyzw") for r in data]
    if not all(abs(math.hypot(*q)-1)<.001 for q in rotations):
        errors.append("invalid head rotations")
    angle = max(math.degrees(2*math.acos(min(1,abs(sum(a*b for a,b in zip(rotations[0],q))))))
                for q in rotations)
    print(f"largest orientation change from start {angle:.2f} deg")
    if angle < 3:
        errors.append("insufficient turn")
    for hand in ("left_grip_", "right_grip_"):
        tracked = [r for r in data if int(r[hand+"flags"]) == 15]
        print(hand, f"{len(tracked)}/{len(data)} optical", end=" ")
        points = [tuple(float(r[hand+a]) for a in "xyz") for r in tracked]
        span = max((math.dist(p, points[0]) for p in points), default=0)
        print(f"max change from first tracked grip {span*1000:.1f} mm")
        if len(tracked) < 10 or not span > .01:
            errors.append(hand+"insufficient optical movement")
    if errors:
        raise SystemExit(", ".join(errors))


if __name__ == "__main__":
    check(sys.argv[1])
