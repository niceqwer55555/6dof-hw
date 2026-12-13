"""Inspect the CV10 kit's independent controller reports and short-exposure stereo capture."""

import argparse
from collections import defaultdict
import csv
from pathlib import Path
import struct
import zlib

import cv2
import numpy as np


IMAGE_SHAPE = (480, 640)
IMAGE_BYTES = IMAGE_SHAPE[0] * IMAGE_SHAPE[1]
FRAME = struct.Struct(">QQIH")


def optical_recording(path):
    capture = memoryview(zlib.decompress(path.read_bytes()))
    if capture[:4] != b"PXC1":
        raise ValueError("Expected a PXC1 hand capture")
    offset = 4
    calibration = []
    for _ in range(3):
        (size,) = struct.unpack_from(">I", capture, offset)
        offset += 4
        if size > 2048 or offset + size > len(capture):
            raise ValueError("Invalid calibration block")
        calibration.append(capture[offset:offset + size])
        offset += size
    payload = FRAME.size + 2 * IMAGE_BYTES
    if (len(capture) - offset) % payload:
        raise ValueError("Truncated controller image capture")
    return calibration, (
        (*FRAME.unpack_from(capture, pos), np.frombuffer(
            capture[pos + FRAME.size:pos + payload], np.uint8).reshape(2, *IMAGE_SHAPE))
        for pos in range(offset, len(capture), payload)
    )


def infrared_candidates(image):
    bright = (image >= 45).astype(np.uint8)
    _, _, stats, centers = cv2.connectedComponentsWithStats(bright, connectivity=8)
    size = stats[1:, cv2.CC_STAT_AREA]
    width = stats[1:, cv2.CC_STAT_WIDTH]
    height = stats[1:, cv2.CC_STAT_HEIGHT]
    keep = (size >= 2) & (size <= 180) & (width <= 18) & (height <= 18)
    return centers[1:][keep]


def controller_inputs(path):
    inputs = defaultdict(list)
    with path.open(encoding="utf-8", newline="") as file:
        for row in csv.DictReader(file):
            inputs[row["side"]].append(row)
    for side in ("L", "R"):
        rows = inputs[side]
        if not rows:
            print(f"{side}: no live controller reports")
            continue
        print(f"{side}: {len(rows)} reports, button masks {sorted({int(r['buttons']) for r in rows})}")
        for field in ("stick_x", "stick_y", "trigger", "grip"):
            values = [float(row[field]) for row in rows]
            print(f"  {field}: {min(values):.3f} to {max(values):.3f}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("inputs", type=Path)
    parser.add_argument("optical", type=Path)
    parser.add_argument("--spots", type=Path, help="Write candidate image coordinates to CSV")
    args = parser.parse_args()
    controller_inputs(args.inputs)
    calibration, frames = optical_recording(args.optical)
    print("Calibration bytes (locator, left, right):", [len(block) for block in calibration])
    candidates = []
    counts = []
    for host, locator, number, exposure, images in frames:
        spots = [infrared_candidates(image) for image in images]
        counts.append(tuple(len(eye) for eye in spots))
        for eye, points in enumerate(spots):
            for x, y in points:
                candidates.append((host, locator, number, exposure, eye, x, y))
    if counts:
        print("Short-exposure frames:", len(counts))
        print("Maximum spot candidates in each view:", np.max(counts, axis=0))
        print("Frames with candidates in both views:", sum(l > 0 and r > 0 for l, r in counts))
    if args.spots:
        with args.spots.open("w", encoding="utf-8", newline="") as output:
            writer = csv.writer(output)
            writer.writerow(("host_ns", "locator_ns", "frame", "exposure_us", "camera", "x_px", "y_px"))
            writer.writerows(candidates)


if __name__ == "__main__":
    main()
