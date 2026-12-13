"""Export a paired background/gyro replay for HeadReplay.java from a PXL1 recording."""
import argparse
import struct
import cv2
import numpy as np
from pxl import Imu, Stereo, packets, read_header
from stereo_pose import StereoEstimator


def export(source, out):
    cv2.setRNGSeed(0)
    cv2.setNumThreads(4)
    header = read_header(source)
    estimator = StereoEstimator(header)
    start = source.tell()
    best = 7
    for i, frame in enumerate(p for p in packets(source) if isinstance(p, Stereo)):
        if i >= 15:
            break
        points, desc = estimator.landmarks(frame)
        keep = np.linalg.norm(points, axis=1) > .65
        if desc is not None and keep.sum() > best:
            model, descriptors, best = points[keep], desc[keep], keep.sum()
    if best < 24:
        raise ValueError("Insufficient background landmarks")
    source.seek(start)
    out.write(header)
    for packet in packets(source):
        if isinstance(packet, Imu):
            out.write(struct.pack(">BQ3f", 1, packet.timestamp, *packet.axes[3:]))
            continue
        rays, desc = estimator.features(packet.left, estimator.left)
        a, b = estimator.matches(descriptors, desc, .78).T
        _, unique = np.unique(b, return_index=True)
        a, b = a[sorted(unique)], b[sorted(unique)]
        if len(a) < 8:
            continue
        ok, r, t, inside = cv2.solvePnPRansac(
            model[a], rays[b], np.eye(3), None, iterationsCount=300,
            reprojectionError=2.8/estimator.left[0][0, 0], confidence=.995, flags=cv2.SOLVEPNP_EPNP)
        if not ok or len(inside) < 8:
            continue
        position = -cv2.Rodrigues(r)[0].T @ t
        out.write(struct.pack(">BQ6di", 2, packet.timestamp, *position.ravel(), *-r.ravel(), len(inside)))
        cloud = np.column_stack((model[a[inside.ravel()]], rays[b[inside.ravel()]]))
        out.write(cloud.astype(">f8").tobytes())


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("recording")
    parser.add_argument("output")
    args = parser.parse_args()
    with open(args.recording, "rb") as recording, open(args.output, "xb") as output:
        export(recording, output)
