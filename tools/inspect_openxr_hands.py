"""Summarize OpenXR hand tracking and trigger reports collected by ProbeActivity."""
import argparse
import csv
from itertools import groupby
from statistics import median, pstdev


def tracked(row, key):
    return int(row[key]) & 15 == 15


def grip(row, side):
    """Rotate world displacement by the inverse head quaternion."""
    a, b, c = (float(row[f"{side}_grip_{k}"]) - float(row[f"{k}_m"]) for k in "xyz")
    x, y, z = (-float(row[f"q{k}"]) for k in "xyz")
    w = float(row["qw"])
    u, v, t = 2*(y*c-z*b), 2*(z*a-x*c), 2*(x*b-y*a)
    return a+w*u+y*t-z*v, b+w*v+z*u-x*t, c+w*t+x*v-y*u


def report(path):
    with open(path, encoding="utf-8-sig", newline="") as source:
        rows = list(csv.DictReader(source))
    if not rows:
        raise ValueError("No OpenXR samples")
    start = int(rows[0]["monotonic_ns"])

    def elapsed(row):
        return (int(row["monotonic_ns"])-start)*1e-9

    print(f"{path}  {len(rows)} polls over {elapsed(rows[-1]):.3f} s")
    print("Head tracked", sum(tracked(r, "flags") for r in rows))
    both = [r for r in rows if all(tracked(r, k+"_grip_flags") for k in ("left", "right"))]
    ordered = sum(grip(r, "left")[0] < grip(r, "right")[0] for r in both)
    print(f"Both {len(both)}/{len(rows)} ({len(both)/len(rows):.1%}), left on left {ordered}/{len(both)}")
    for side in ("left", "right"):
        key = side + "_grip_flags"
        first = next((i for i, r in enumerate(rows) if tracked(r, key)), None)
        hits = sum(tracked(r, key) for r in rows)
        aim = sum(tracked(r, side + "_aim_flags") for r in rows)
        print(f"{side} grip {hits}, aim {aim}")
        if first is not None:
            print(f"  first tracked poll {elapsed(rows[first]):.3f} s, then {hits}/{len(rows)-first}")
        for down, batch in groupby(rows, lambda r: float(r[side+"_trigger"]) > 0):
            if down:
                press = list(batch)
                hits = sum(tracked(r, key) for r in press)
                peak = max(float(r[side+"_trigger"]) for r in press)
                print(f"  press {elapsed(press[0]):.3f}-{elapsed(press[-1]):.3f} s, peak {peak}, tracked {hits}/{len(press)}")
    print("second,side,tracked_polls,median_x_mm,median_y_mm,median_z_mm,sd_x_mm,sd_y_mm,sd_z_mm")
    for sec, batch in groupby(rows, lambda r: int(elapsed(r))):
        window = list(batch)
        for side in ("left", "right"):
            points = [grip(r, side) for r in window if tracked(r, side+"_grip_flags")]
            stats = [f"{fn(axis)*1000:.2f}" for fn in (median, pstdev) for axis in zip(*points)]
            print(sec, side, len(points), *(stats or [""]*6), sep=",")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("recording", nargs="+")
    for recording in parser.parse_args().recording:
        report(recording)
