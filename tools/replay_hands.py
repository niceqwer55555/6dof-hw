"""Fit the factory controller LED models to a recorded CV10 short-exposure stream."""

import argparse
import csv
from itertools import combinations, permutations
from pathlib import Path
import struct
import zipfile

import cv2
import numpy as np

from inspect_hands import infrared_candidates, optical_recording


class Camera:
    def __init__(self, calibration, eye):
        offset = 0x40 + eye * 0x130
        fx, fy, cx, cy = struct.unpack_from("<4d", calibration, offset + 0x26)
        d = struct.unpack_from("<8d", calibration, offset + 0x48)
        self.k = np.array([[fx, 0, cx], [0, fy, cy], [0, 0, 1]])
        self.d = np.array([d[0], d[1], d[3], d[4]])
        qx, qy, qz, qw, *translation = struct.unpack_from("<7d", calibration, offset + 0x9c)
        axis = np.array([qx, qy, qz])
        sine = np.linalg.norm(axis)
        rotation_vector = axis * (2 * np.arctan2(sine, qw) / sine) if sine else axis
        self.rotation = cv2.Rodrigues(rotation_vector)[0]
        self.translation = np.array(translation)

    def into(self, other, points):
        return (points @ self.rotation.T + (self.translation - other.translation)) @ other.rotation

    def project(self, points):
        radius = np.linalg.norm(points[:, :2], axis=1)
        theta = np.arctan2(radius, points[:, 2])
        distorted = theta * np.polynomial.polynomial.polyval(theta**2, [1, *self.d])
        scale = distorted / np.maximum(radius, 1e-12)
        return (points[:, :2] * scale[:, None]) * self.k.diagonal()[:2] + self.k[:2, 2]


class FactoryModel:
    def __init__(self, template, eeprom, side):
        if len(template) != 0x1c38:
            raise ValueError("Invalid factory hand-config.bin")
        points = None
        if len(eeprom) >= 0x218:
            factory_points = np.array(struct.unpack_from("<48d", eeprom, 0x98)).reshape(16, 3)
            if np.any(factory_points):
                points = factory_points
        if points is None:
            base = side * 0xc18
            points = np.array([struct.unpack_from("<3f", template, base + 0x1a8 + i * 0x1c)
                               for i in range(16)])
        if not np.all(np.isfinite(points)) or len(np.unique(points, axis=0)) < 6:
            raise ValueError("Controller LED positions are invalid")
        self.points = points
        self.triangles = points[np.array(list(permutations(range(len(points)), 3)))]
        self.edge_lengths = triangle_edges(self.triangles)


def triangle_edges(triangle):
    return np.linalg.norm(triangle[..., [1, 2, 2], :] - triangle[..., [0, 0, 1], :], axis=-1)


def rays(camera, points):
    if len(points) == 0:
        return np.empty((0, 2))
    return cv2.fisheye.undistortPoints(points[:, None, :], camera.k, camera.d).reshape(-1, 2)


def triangulated_triangles(cameras, points, normalized):
    """Seed only from metric triangles with distinct observations in both cameras."""
    if min(map(len, points)) < 4:
        return []
    first, second = cameras
    projections = (np.column_stack((np.eye(3), np.zeros(3))),
                   np.column_stack((second.rotation.T @ first.rotation,
                                    second.rotation.T @ (first.translation - second.translation))))
    ids = np.indices((len(points[0]), len(points[1]))).reshape(2, -1)
    homogeneous = cv2.triangulatePoints(*projections, normalized[0][ids[0]].T, normalized[1][ids[1]].T)
    with np.errstate(divide="ignore", invalid="ignore"):
        first_points = (homogeneous[:3] / homogeneous[3]).T
        second_points = first.into(second, first_points)
        norms = np.linalg.norm(first_points, axis=1)
        valid = (first_points[:, 2] > 0.09) & (second_points[:, 2] > 0.09) & (norms > 0.20) & (norms < 1.5)
        for camera, xyz, spots, observations in zip(cameras, (first_points, second_points), points, ids):
            valid &= np.linalg.norm(camera.project(xyz) - spots[observations], axis=1) < 1.6
    xyz = first_points[valid]
    pairs = ids[:, valid].T
    triangles = []
    for triangle in combinations(range(len(xyz)), 3):
        indices = pairs[list(triangle)]
        if len(set(indices[:, 0])) != 3 or len(set(indices[:, 1])) != 3:
            continue
        edges = triangle_edges(xyz[list(triangle)])
        if edges.max() < 0.12 and edges.min() > 0.008:
            triangles.append((indices, edges))
    return triangles


def correspondences(projected, observed, tolerance):
    differences = projected[:, None, :] - observed
    squared = np.sum(differences * differences, axis=-1)
    leds, spots = np.nonzero(squared <= tolerance**2)
    used_leds = set()
    used_spots = set()
    matches = []
    for index in np.argsort(squared[leds, spots]):
        led, spot = leds[index], spots[index]
        if led in used_leds or spot in used_spots:
            continue
        used_leds.add(led)
        used_spots.add(spot)
        matches.append((led, spot, squared[led, spot]))
    return np.asarray(matches)


def groups(observed):
    """Keep a distant second controller or a small isolated artifact out of the seed triangles."""
    distances = np.linalg.norm(observed[:, None] - observed, axis=-1)
    remaining = set(range(len(observed)))
    while remaining:
        pending = [remaining.pop()]
        component = []
        while pending:
            point = pending.pop()
            component.append(point)
            neighbors = remaining.intersection(np.flatnonzero(distances[point] < 48))
            pending.extend(neighbors)
            remaining.difference_update(neighbors)
        if len(component) >= 6:
            yield observed[sorted(component)]


def widest_triangles(observed):
    options = np.array(list(combinations(range(len(observed)), 3)))
    edges = observed[options[:, 1:]] - observed[options[:, 0, None]]
    areas = np.abs(edges[:, 0, 0] * edges[:, 1, 1] - edges[:, 0, 1] * edges[:, 1, 0])
    return options[np.argsort(areas)[-3:]]


def metric_seeds(model, triangles, eye):
    for indices, edges in triangles:
        eligible = np.max(np.abs(model.edge_lengths - edges), axis=1) < 0.0075
        if np.any(eligible):
            yield indices[:, eye], model.triangles[eligible]


def fit(camera, model, observed, normalized, seeds, other=None, other_observed=None):
    identity = np.eye(3)
    best = None
    best_score = (0, 5, -np.inf)
    for selected, triangles in seeds:
        if np.any(np.abs(normalized[selected]) > 50):
            continue
        bearings = normalized[selected]
        for triangle in triangles:
            _, rotations, translations = cv2.solveP3P(triangle, bearings, identity, None, cv2.SOLVEPNP_AP3P)
            for rvec, tvec in zip(rotations, translations):
                if tvec[2, 0] <= 0.08 or not 0.12 < np.linalg.norm(tvec) < 1.6:
                    continue
                rotated = model.points @ cv2.Rodrigues(rvec)[0].T + tvec.ravel()
                matches = correspondences(camera.project(rotated), observed, 2.3)
                if len(matches) < 5:
                    continue
                led, spot = matches[:, :2].astype(int).T
                rvec, tvec = cv2.solvePnPRefineLM(model.points[led], normalized[spot], identity, None, rvec, tvec)
                rotated = model.points @ cv2.Rodrigues(rvec)[0].T + tvec.ravel()
                matches = correspondences(camera.project(rotated), observed, 1.45)
                if len(matches) < 6 or np.any(rotated[:, 2] <= 0):
                    continue
                secondary_count = shared = 0
                error = matches[:, 2]
                if other is not None:
                    projected_other = camera.into(other, rotated)
                    if np.any(projected_other[:, 2] <= 0):
                        continue
                    secondary = correspondences(other.project(projected_other), other_observed, 2.2)
                    if len(secondary) < 4:
                        continue
                    secondary_count = len(secondary)
                    shared = len(set(matches[:, 0]).intersection(secondary[:, 0]))
                    if shared < 4:
                        continue
                    error = np.concatenate((error, secondary[:, 2]))
                rms = np.sqrt(error.mean())
                score = (shared, len(matches) + secondary_count, -rms)
                if score > best_score:
                    best_score = score
                    ids = sorted(matches[:, 0].astype(int))
                    best = (len(matches), secondary_count, shared, rms, tvec.ravel(), rvec.ravel(), ids)
    return best


def read_template(path):
    if path.suffix.casefold() == ".apk":
        with zipfile.ZipFile(path) as package:
            return package.read("assets/cv10-kit-sdk/hand-config.bin")
    return path.read_bytes()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("capture", type=Path)
    parser.add_argument("template", type=Path, help="Original hand-config.bin or the Monado CV10 preview APK")
    parser.add_argument("output", type=Path)
    parser.add_argument("--frames", type=int, nargs="+", help="Limit evaluation to these camera frame numbers")
    parser.add_argument("--stereo", action="store_true", help="Require four of the same LEDs in both cameras")
    args = parser.parse_args()
    calibration, frames = optical_recording(args.capture)
    if len(calibration[0]) < 0x40 + 0x130 + 0x9c + 7 * 8:
        parser.error("The capture does not contain both locator camera calibrations")
    template = read_template(args.template)
    cameras = [Camera(calibration[0], eye) for eye in range(2)]
    models = [FactoryModel(template, calibration[1 + side], side) for side in range(2)]
    with args.output.open("w", encoding="utf-8", newline="") as file:
        writer = csv.writer(file)
        writer.writerow(("host_ns", "locator_ns", "frame", "camera", "model", "candidates", "inliers",
                         "other_inliers", "shared_inliers", "rms_px", "x_m", "y_m", "z_m", "rx_rad", "ry_rad",
                         "rz_rad", "led_indices"))
        for host, clock, number, _, images in frames:
            if args.frames and number not in args.frames:
                continue
            points = [infrared_candidates(image) for image in images]
            if args.stereo:
                normalized = [rays(camera, observed) for camera, observed in zip(cameras, points)]
                triangles = triangulated_triangles(cameras, points, normalized)
            for eye, camera in enumerate(cameras):
                other = cameras[1 - eye] if args.stereo else None
                for observed in (points[eye],) if args.stereo else groups(points[eye]):
                    if len(observed) < 6:
                        continue
                    bearings = normalized[eye] if args.stereo else rays(camera, observed)
                    for side, model in zip(("L", "R"), models):
                        seeds = (metric_seeds(model, triangles, eye) if args.stereo else
                                 ((indices, model.triangles) for indices in widest_triangles(observed)))
                        result = fit(camera, model, observed, bearings, seeds, other, points[1 - eye])
                        if result is not None:
                            count, secondary, shared, rms, position, rotation, ids = result
                            writer.writerow((host, clock, number, eye, side, len(observed), count, secondary, shared,
                                             rms, *position, *rotation, " ".join(map(str, ids))))


if __name__ == "__main__":
    main()
