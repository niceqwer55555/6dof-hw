"""OpenXR stationary noise during tracking, plus separate loss/recovery steps."""
import argparse
from math import dist, sqrt, acos, degrees
from statistics import mean, median
from inspect_openxr_hands import grip, tracked
import csv


def p95(values):
    return sorted(values)[int(.95*(len(values)-1))]


def measure(path):
    with open(path, encoding="utf-8-sig", newline="") as f:
        rows = list(csv.DictReader(f))
    print(path, len(rows), "polls")
    for side in ("head", "left", "right"):
        valid = [tracked(r,"flags") and (side=="head" or tracked(r,side+"_grip_flags")) for r in rows]
        points = [tuple(float(r[k+"_m"]) for k in "xyz") if side=="head" else grip(r,side) for r in rows]
        def usable(r):
            # A fallback position is valid even when it is no longer tracked.
            return int(r["flags"]) & 3 == 3 and (side=="head" or int(r[side+"_grip_flags"]) & 3 == 3)
        for state, name in ((False,"loss"),(True,"recovery")):
            changes = [1000*dist(points[i-1],points[i]) for i in range(1,len(points))
                       if valid[i]==state and valid[i-1]!=state and usable(rows[i-1]) and usable(rows[i])]
            if changes:
                print(f"{side} {name} {len(changes)} steps, max {max(changes):.2f} mm")
        p = [v for v,ok in zip(points,valid) if ok]
        if len(p)<2:
            print(side,"not enough tracked polls")
            continue
        center = tuple(median(axis) for axis in zip(*p))
        radii = [1000*dist(x,center) for x in p]
        steps = [1000*dist(points[i-1],points[i]) for i in range(1,len(points)) if valid[i] and valid[i-1]]
        print(f"{side} {len(p)}/{len(rows)} distance from median RMS {sqrt(mean(x*x for x in radii)):.2f} P95 {p95(radii):.2f} mm", end=" ")
        if steps:
            print(f"step P95 {p95(steps):.2f} max {max(steps):.2f} mm")
        else:
            print("no consecutive samples")
    # In LOCAL space the same delayed head correction can displace both grips together.
    def displacement(a,b,side):
        return tuple(float(b[side+"_grip_"+axis])-float(a[side+"_grip_"+axis]) for axis in "xyz")

    jumps = 0
    for a,b in zip(rows,rows[1:]):
        if not all(tracked(r, side+"_grip_flags") for r in (a,b) for side in ("left","right")):
            continue
        left = displacement(a,b,"left")
        right = displacement(a,b,"right")
        if min(dist(left,(0,0,0)),dist(right,(0,0,0))) > .025 and dist(left,right) < .003:
            jumps += 1
    print("Common grip jumps above 25 mm with vector difference under 3 mm",jumps)

    def unit(r):
        q = tuple(float(r['q'+k]) for k in 'xyzw')
        norm = sqrt(sum(x*x for x in q))
        return tuple(x/norm for x in q)
    def angular_step(a,b):
        return degrees(2*acos(min(1,abs(sum(x*y for x,y in zip(unit(a),unit(b)))))))
    angles=[angular_step(a,b) for a,b in zip(rows,rows[1:]) if tracked(a,"flags") and tracked(b,"flags")]
    if angles:
        print(f"head angular step P95 {p95(angles):.4f} max {max(angles):.4f} deg")
    recovered=[angular_step(a,b) for a,b in zip(rows,rows[1:])
               if int(a["flags"]) & 1 and not tracked(a,"flags") and tracked(b,"flags")]
    if recovered:
        print(f"head recovery angular step max {max(recovered):.4f} deg")


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("recording",nargs="+")
    for path in parser.parse_args().recording:
        measure(path)
