#!/usr/bin/env python3
"""Stage Parallax's USB tracker in a local checkout of the pinned Monado CV10 source."""

import argparse
from pathlib import Path
import shutil
import subprocess


REVISION = "2a4d76716acab6e86c99f91403bdb3e3130083da"
ANDROID = Path("src/xrt/targets/openxr_android/src/main/java")
RUNTIME = Path("org/freedesktop/monado/openxr_runtime")
USB = Path("dev/parallax/cv10")
RUNTIME_SOURCES = (
    "Cv10KitCalibration.java", "Cv10KitHandParameters.java", "Cv10KitHid.java", "Cv10KitReport.java",
    "Cv10KitSlamParameters.java",
    "StereoHands.java", "OpticalHands.java", "HandPointer.java", "HandHeight.java", "PlaneCalibration.java", "PlaneSetup.java", "GyroPose.java", "GyroTrace.java", "ParallaxRuntimePose.java", "ParallaxVisualProbe.java", "StereoOdometry.java",
)


def git(checkout, *args, check=True):
    return subprocess.run(["git", "-C", str(checkout), *args], check=check, capture_output=True, text=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("checkout", type=Path)
    args = parser.parse_args()
    checkout = args.checkout.resolve(strict=True)
    project = Path(__file__).resolve().parent.parent
    if git(checkout, "rev-parse", "HEAD").stdout.strip() != REVISION:
        parser.error(f"expected Monado commit {REVISION}")
    for name in ("monado-parallax-runtime.patch", "monado-cv10-hand-inputs.patch",
                 "monado-cv10-kit-profile.patch", "monado-cv10-head-fallback.patch"):
        patch = project / "patches" / name
        if git(checkout, "apply", "--reverse", "--check", str(patch), check=False).returncode:
            forward = git(checkout, "apply", "--check", str(patch), check=False)
            if forward.returncode:
                parser.error(forward.stderr.strip())
            git(checkout, "apply", str(patch))

    source = project / "app/src/main/java"
    for package, names in ((RUNTIME, RUNTIME_SOURCES), (USB, ("FrameAssembly.java", "LocatorVideo.java"))):
        destination = checkout / ANDROID / package
        destination.mkdir(parents=True, exist_ok=True)
        for name in names:
            shutil.copyfile(source / package / name, destination / name)
    print(f"Staged Parallax in {checkout}")


if __name__ == "__main__":
    main()
