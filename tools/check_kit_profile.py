#!/usr/bin/env python3
"""Validate the CV10 kit profile in a staged Monado checkout and optional preview APK."""
import argparse
import json
from pathlib import Path
import re
import zipfile

KIT = "/interaction_profiles/huawei/6dof_controller"
PHONE = "/interaction_profiles/huawei/controller"
TOUCH = "/interaction_profiles/oculus/touch_controller"
SIMPLE = "/interaction_profiles/khr/simple_controller"
GENERIC = "/interaction_profiles/khr/generic_controller"


def check(checkout, apk):
    src = checkout / "src/xrt"
    profiles = json.loads((src / "auxiliary/bindings/bindings.json").read_text(encoding="utf-8"))["profiles"]
    assert profiles[PHONE]["monado_device"] == "XRT_DEVICE_HUAWEI_CONTROLLER"
    assert profiles[TOUCH]["monado_device"] == "XRT_DEVICE_TOUCH_CONTROLLER"
    assert profiles[SIMPLE]["monado_device"] == "XRT_DEVICE_SIMPLE_CONTROLLER"
    kit = profiles[KIT]
    assert kit["monado_device"] == "XRT_DEVICE_CV10_KIT"
    assert set(kit["subaction_paths"]) == {"/user/hand/left", "/user/hand/right"}
    paths = kit["subpaths"]
    for path, component, expected in (
        ("aim", "pose", "SIMPLE_AIM_POSE"), ("grip", "pose", "SIMPLE_GRIP_POSE"),
        ("trigger", "value", "TOUCH_TRIGGER_VALUE"), ("squeeze", "value", "TOUCH_SQUEEZE_VALUE"),
        ("thumbstick", "position", "TOUCH_THUMBSTICK"), ("thumbstick", "click", "TOUCH_THUMBSTICK_CLICK"),
    ):
        entry = paths["/input/" + path]
        assert component in entry["components"] and "side" not in entry, path
        assert entry["monado_bindings"][component] == "XRT_INPUT_" + expected, path

    driver = (src / "drivers/android/cv10_controller.c").read_text(encoding="utf-8")
    start = driver.index("xdev->inputs[CV10_SELECT].name")
    inputs = set(re.findall(r"XRT_INPUT_[A-Z0-9_]+", driver[start:driver.index("xdev->inputs[CV10_PAD_CLICK].name", start)]))
    for name, entry in paths.items():
        for link in entry["monado_bindings"].values():
            if link:
                assert link in inputs, (name, link)
    actions = src / "state_trackers/oxr/actions"
    resolver = (actions / "oxr_resolver_for_profiles.c").read_text(encoding="utf-8")
    mapping = (actions / "oxr_resolver_for_bindings.c").read_text(encoding="utf-8")
    assert profiles[GENERIC]["monado_device"] == "XRT_DEVICE_GENERIC_CONTROLLER"
    order = [resolver.index("suggested_profiles, " + profiles[key]["monado_device"] + ",")
             for key in (TOUCH, GENERIC, SIMPLE)]
    assert order == sorted(order), "Prefer full analog profiles before Simple"
    for name, entry in profiles[GENERIC]["subpaths"].items():
        if name.startswith("/input/"):
            for link in entry["monado_bindings"].values():
                assert "case " + link + ":" in mapping, name
    assert paths["/input/grip"]["monado_bindings"]["click"] == "XRT_INPUT_TOUCH_SQUEEZE_VALUE"
    if apk:
        with zipfile.ZipFile(apk) as z:
            runtime = z.read("lib/arm64-v8a/libopenxr_monado.so")
            for path in (KIT, PHONE, TOUCH, GENERIC, SIMPLE):
                assert path.encode() + bytes(1) in runtime, path
    print("CV10 6DoF input mapping and compatible profiles passed.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("checkout", type=Path)
    parser.add_argument("--apk", type=Path)
    args = parser.parse_args()
    check(args.checkout, args.apk)
