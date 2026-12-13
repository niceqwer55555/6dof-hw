# SPDX-License-Identifier: GPL-3.0-or-later
"""Read the bounded PXL1 captures produced by Parallax on Android."""

import struct
from typing import NamedTuple


WIDTH, HEIGHT = 640, 480
IMAGE_BYTES = WIDTH * HEIGHT


class Imu(NamedTuple):
    timestamp: int
    axes: tuple


class Stereo(NamedTuple):
    timestamp: int
    number: int
    exposure: int
    left: bytes
    right: bytes


def read_exact(source, size):
    data = source.read(size)
    if len(data) != size:
        raise ValueError("Recording ends inside a packet")
    return data


def read_header(source):
    if read_exact(source, 4) != b"PXL1":
        raise ValueError("Expected a Parallax PXL1 recording")
    return read_exact(source, 0x840)


def packets(source):
    while kind := source.read(1):
        if kind == b"\x01":
            timestamp, *axes = struct.unpack(">Q6f", read_exact(source, 32))
            yield Imu(timestamp, tuple(axes))
        elif kind == b"\x02":
            timestamp, number, exposure = struct.unpack(">QIH", read_exact(source, 14))
            yield Stereo(timestamp, number, exposure,
                         read_exact(source, IMAGE_BYTES), read_exact(source, IMAGE_BYTES))
        else:
            raise ValueError(f"Unexpected packet type {kind.hex()}")
