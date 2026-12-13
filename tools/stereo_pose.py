# SPDX-License-Identifier: GPL-3.0-or-later
"""Estimate metric camera poses relative to a stereo keyframe in a PXL1 capture."""

import argparse
import csv
from pathlib import Path
import struct

import cv2
import numpy as np

from pxl import HEIGHT, WIDTH, Stereo, packets, read_header


def camera_parameters(config, camera):
    start = 8 + 0x130 * camera
    fx, fy, cx, cy = struct.unpack_from("<4d", config, start + 0x40)
    modes = struct.unpack_from("<II", config, start + 0x60)
    if modes != (2, 2):
        raise ValueError(f"Camera {camera} has unsupported distortion modes {modes}")
    k = np.array([[fx, 0, cx], [0, fy, cy], [0, 0, 1]])
    d = np.array(struct.unpack_from("<8d", config, start + 0x68))
    camera_to_imu = np.array(struct.unpack_from("<16d", config, start + 0xA8)).reshape((4, 4))
    # The KB fit with these four coefficients gives the most consistent stereo matches in the capture.
    return k, d[[0, 1, 6, 7]], camera_to_imu


class StereoEstimator:
    def __init__(self, config):
        self.left, self.right = [camera_parameters(config, i) for i in range(2)]
        self.left_to_right = np.linalg.inv(self.right[2]) @ self.left[2]
        tx, ty, tz = self.left_to_right[:3, 3]
        cross = np.array([[0, -tz, ty], [tz, 0, -tx], [-ty, tx, 0]])
        self.essential = cross @ self.left_to_right[:3, :3]
        self.detector = cv2.SIFT_create(nfeatures=2300, contrastThreshold=0.013)
        self.equalize = cv2.createCLAHE(clipLimit=2.0, tileGridSize=(8, 8))
        self.matcher = cv2.BFMatcher()

    def features(self, image, calibration):
        k, d, _ = calibration
        gray = np.frombuffer(image, np.uint8).reshape((HEIGHT, WIDTH))
        keypoints, descriptors = self.detector.detectAndCompute(self.equalize.apply(gray), None)
        if not keypoints:
            return np.empty((0, 2)), None
        points = np.array([point.pt for point in keypoints], np.float64).reshape((-1, 1, 2))
        rays = cv2.fisheye.undistortPoints(points, k, d).reshape((-1, 2))
        return rays, descriptors

    def matches(self, first, second, ratio):
        if first is None or second is None or len(second) < 2:
            return np.empty((0, 2), np.int32)
        pairs = [(a.queryIdx, a.trainIdx) for a, b in self.matcher.knnMatch(first, second, k=2)
                 if a.distance < ratio * b.distance]
        return np.asarray(pairs, np.int32).reshape((-1, 2))

    def landmarks(self, frame):
        left_rays, left_desc = self.features(frame.left, self.left)
        right_rays, right_desc = self.features(frame.right, self.right)
        left, right = self.matches(left_desc, right_desc, 0.75).T
        if len(left) < 8:
            return np.empty((0, 3)), None
        a, b = left_rays[left], right_rays[right]
        a_ray = np.column_stack((a, np.ones(len(a))))
        b_ray = np.column_stack((b, np.ones(len(b))))
        epipolar_line = a_ray @ self.essential.T
        error = np.abs(np.sum(epipolar_line * b_ray, axis=1)) / np.linalg.norm(epipolar_line[:, :2], axis=1)
        homogeneous = cv2.triangulatePoints(np.eye(3, 4), self.left_to_right[:3], a.T, b.T)
        with np.errstate(divide="ignore", invalid="ignore"):
            points = (homogeneous[:3] / homogeneous[3]).T
            in_right = points @ self.left_to_right[:3, :3].T + self.left_to_right[:3, 3]
        keep = (error * self.right[0][1, 1] < 2) & (points[:, 2] > 0.15) & (points[:, 2] < 6)
        keep &= in_right[:, 2] > 0.15
        return points[keep], left_desc[left][keep]

    def pose(self, frame, points, descriptors):
        rays, frame_descriptors = self.features(frame.left, self.left)
        first, current = self.matches(descriptors, frame_descriptors, 0.78).T
        if len(first) < 8:
            return None
        ok, rotation, translation, inliers = cv2.solvePnPRansac(
            points[first], rays[current], np.eye(3), None, iterationsCount=300,
            reprojectionError=2.8 / self.left[0][0, 0], confidence=0.995, flags=cv2.SOLVEPNP_EPNP,
        )
        if not ok or len(inliers) < 8:
            return None
        camera_to_reference = cv2.Rodrigues(rotation)[0].T
        position = (-camera_to_reference @ translation).ravel()
        return position, cv2.Rodrigues(camera_to_reference)[0].ravel(), len(inliers)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("recording", type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--stride", type=int, default=5, help="Estimate one pose per N frames")
    args = parser.parse_args()
    if args.stride < 1:
        parser.error("--stride must be positive")

    cv2.setRNGSeed(0)
    with args.recording.open("rb") as source:
        estimator = StereoEstimator(read_header(source))
        images = (packet for packet in packets(source) if isinstance(packet, Stereo))
        candidates, sampled = [], []
        for index, frame in enumerate(images):
            if index < 54 and index % 5 == 3:
                candidates.append((index, *estimator.landmarks(frame)))
            if index % args.stride == 0:
                sampled.append(frame)
    if not candidates:
        raise SystemExit("Need at least four stereo frames")
    keyframe, points, descriptors = max(candidates, key=lambda candidate: len(candidate[1]))
    if len(points) < 8:
        raise SystemExit("No stereo keyframe with at least eight triangulated points")

    t0 = sampled[0].timestamp
    count = 0
    with args.output.open("w", encoding="utf-8", newline="") as output:
        writer = csv.writer(output)
        writer.writerow(("seconds", "x_m", "y_m", "z_m", "rx_rad", "ry_rad", "rz_rad", "inliers"))
        for frame in sampled:
            result = estimator.pose(frame, points, descriptors)
            if result is not None:
                position, rotation, inliers = result
                writer.writerow(((frame.timestamp - t0) / 1e9, *position, *rotation, inliers))
                count += 1
    print(f"Keyframe={keyframe}, landmarks={len(points)}, poses={count}/{len(sampled)}")
    if count == 0:
        raise SystemExit("No valid camera poses")


if __name__ == "__main__":
    main()
