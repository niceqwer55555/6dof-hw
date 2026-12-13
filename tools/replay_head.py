# SPDX-License-Identifier: GPL-3.0-or-later
"""Send a Parallax PXL1 recording to the OEM Windows head SLAM probe."""

import argparse
from collections import Counter
import ctypes as c
import hashlib
import importlib.util
import os
from pathlib import Path
import shutil
import struct
import tempfile
import time

from pxl import HEIGHT, IMAGE_BYTES, WIDTH, Imu, packets, read_header


def send_imu(abi, push, session, lifetime, timestamp, axes):
    for kind in range(2):
        payload = abi.ImuData(kind, timestamp / 1e9, (c.c_float * 3)(*axes[kind * 3:kind * 3 + 3]))
        packet = abi.AlgorithmData(b"fmt:imu", c.sizeof(payload), timestamp, c.addressof(payload), None)
        lifetime.extend((payload, packet))
        status = push(session, c.byref(packet))
        if status:
            raise RuntimeError(f"IMU input returned {status} at {timestamp}")


def send_stereo(abi, push, session, lifetime, timestamp, number, exposure, images):
    pair = c.create_string_buffer(0x78)
    struct.pack_into("<III", pair, 0, 3, 2, 0x101)
    for camera, image_bytes in enumerate(images):
        pixels = c.create_string_buffer(image_bytes, IMAGE_BYTES)
        image = c.create_string_buffer(0x60)
        struct.pack_into("<9I", image, 0, IMAGE_BYTES + len(image), WIDTH, HEIGHT, WIDTH, number, 0, 1, 0, 0)
        struct.pack_into("<d", image, 0x28, timestamp / 1e9)
        struct.pack_into("<d", image, 0x38, exposure / 1e6)
        struct.pack_into("<Q", image, 0x48, c.addressof(pixels))
        leaf = abi.AlgorithmData(abi.IMAGE_FORMAT, len(image), timestamp, c.addressof(image), None)
        struct.pack_into("<Q", pair, 0x10 + camera * 8, c.addressof(leaf))
        lifetime.extend((pixels, image, leaf))
    packet = abi.AlgorithmData(abi.FRAME_FORMAT, len(pair), timestamp, c.addressof(pair), None)
    lifetime.extend((pair, packet))
    status = push(session, c.byref(packet))
    if status:
        raise RuntimeError(f"Stereo input returned {status} at frame {number}")


def replay(abi, source, push, get, session, lifetime):
    start = time.monotonic_ns()
    first_imu = None
    imu_count = stereo_count = 0
    statuses = Counter()
    valid = {}

    def query():
        pose = c.create_string_buffer(0x38)
        packet = abi.AlgorithmData(abi.POSE_FORMAT, len(pose), 0, c.addressof(pose), None)
        status = get(session, c.byref(packet))
        seconds, first_state, second_state, x, y, z = struct.unpack_from("<dIIfff", pose)
        statuses[(status, first_state, second_state)] += 1
        if status == 0 and first_state and second_state and seconds > 0:
            valid[seconds] = (x, y, z)

    for packet in packets(source):
        timestamp = packet.timestamp
        if isinstance(packet, Imu):
            if first_imu is None:
                first_imu = timestamp
            until_input = start + timestamp - first_imu - time.monotonic_ns()
            if until_input > 0:
                time.sleep(until_input / 1e9)
            send_imu(abi, push, session, lifetime, timestamp, packet.axes)
            imu_count += 1
        elif first_imu is not None:
            send_stereo(abi, push, session, lifetime, timestamp, packet.number, packet.exposure,
                        (packet.left, packet.right))
            stereo_count += 1
            query()
        else:
            raise ValueError("Stereo recording must start after the first IMU sample")
    if not imu_count or not stereo_count:
        raise ValueError("Recording must include both IMU and stereo data")
    for _ in range(10):
        time.sleep(0.05)
        query()
    print(f"IMU samples={imu_count}, stereo frames={stereo_count}, distinct valid poses={len(valid)}")
    print(f"Query results (return code, state0, state1): {dict(statuses)}")
    if valid:
        print(f"First valid position={valid[min(valid)]}, last valid position={valid[max(valid)]}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("recording", type=Path)
    parser.add_argument("stock_directory", type=Path)
    parser.add_argument("--abi-probe", required=True, type=Path, help="Path to the EVO probe-slam-head.py")
    args = parser.parse_args()
    if os.name != "nt" or c.sizeof(c.c_void_p) != 8:
        parser.error("OEM replay requires 64-bit Windows Python")
    spec = importlib.util.spec_from_file_location("evo_head_probe", args.abi_probe.resolve(strict=True))
    abi = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(abi)
    vendor = args.stock_directory.resolve(strict=True)
    for name in ("arvr_slam.dll", "VR6DOF.dll"):
        if hashlib.sha256((vendor / name).read_bytes()).hexdigest() != abi.DLL_HASHES[name]:
            parser.error(f"Unexpected {name} version")

    with args.recording.open("rb") as source, tempfile.TemporaryDirectory(prefix="parallax-replay-") as directory:
        parameters = read_header(source)
        scratch = Path(directory)
        config = scratch / "steamVRDriver/huaweiVR/bin/win64/vrglass-handler.xml"
        config.parent.mkdir(parents=True)
        shutil.copyfile(vendor / "vrglass-handler-default.xml", config)
        abi.feed_head_samples = lambda push, get, session, lifetime: replay(
            abi, source, push, get, session, lifetime
        )
        original = Path.cwd()
        os.chdir(scratch)
        try:
            abi.probe(vendor, scratch, parameters, False)
        finally:
            os.chdir(original)


if __name__ == "__main__":
    main()
