#!/usr/bin/env python3
"""Build an isolated CV10 controller test from the user's pinned Wolvic AOSP 1.11 APK."""
from pathlib import Path
import argparse
import hashlib
import subprocess
import zipfile

SOURCE_SHA = "c1cb0f11935c1adc25fc4337baeef1d3445fa357e23cc372b9e421ad67f810cd"
LIB = "lib/arm64-v8a/libnative-lib.so"
PACKAGE = "dev.parallax.wvr1"
ORIGINAL = "com.igalia.wolvic"


def replace_exact(data, old, new, count=1):
    if len(old) != len(new) or data.count(old) != count:
        raise ValueError(f"Unexpected input for {old!r}")
    return data.replace(old, new)


def modify(name, data):
    if name == LIB:
        # OpenXRInputSource::Initialize, CV10 branch only. Select the built-in
        # Huawei 6DoF input mapping (11) instead of the single remote (10).
        offset = 0x14f3fc
        old = bytes.fromhex("48018052688e06b9")
        if data[offset:offset+len(old)] != old:
            raise ValueError("Unexpected Wolvic controller selector")
        return data[:offset] + bytes.fromhex("68018052") + data[offset+4:]
    if name == "AndroidManifest.xml":
        # Preserve Java class names. Separate package, URI host, providers and permission.
        for suffix in ("", ".provider", ".feature.downloads.fileprovider", ".androidx-startup",
                       ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"):
            data = replace_exact(data, (ORIGINAL+suffix+"\0").encode("utf-16le"),
                                 (PACKAGE+suffix+"\0").encode("utf-16le"))
    if name == "resources.arsc":
        data = replace_exact(data, ORIGINAL.encode("utf-16le"), PACKAGE.encode("utf-16le"))
        data = replace_exact(data, b"\x06\x06Wolvic\0", b"\x06\x06WVR 6D\0")
    return data


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    args = parser.parse_args()
    with args.source.open("rb") as f:
        if hashlib.file_digest(f, "sha256").hexdigest() != SOURCE_SHA:
            parser.error("Expected the CV10 Wolvic 1.11 AOSP release APK")
    root = Path(__file__).resolve().parents[1]
    tools = root / ".toolchain"
    build = next((tools / "build36").rglob("aapt2.exe")).parent
    java = next((tools / "jdk17").glob("*/bin/java.exe"))
    out = root / "app/build/wolvic-kit"
    out.mkdir(parents=True, exist_ok=True)
    unsigned = out / "unsigned.apk"
    aligned = out / "aligned.apk"
    signed = out / "WVR-6D.apk"
    with zipfile.ZipFile(args.source) as z, zipfile.ZipFile(unsigned, "w") as result:
        for name in ("assets/hvr_6dof_left.obj","assets/hvr_6dof_right.obj",LIB):
            z.getinfo(name)
        for item in z.infolist():
            data = modify(item.filename, z.read(item))
            item.extra = b""
            result.writestr(item, data, compresslevel=2)
    subprocess.run([build/"zipalign.exe", "-f", "-P", "16", "4", unsigned, aligned],check=True)
    signer = [java, "-jar", build/"lib/apksigner.jar"]
    subprocess.run([*signer, "sign", "--ks", tools/"parallax-debug.keystore", "--ks-pass", "pass:android",
                    "--key-pass", "pass:android", "--out", signed, aligned],check=True)
    subprocess.run([*signer,"verify",signed],check=True)
    meta = subprocess.check_output([build/"aapt2.exe","dump","badging",signed])
    if f"package: name='{PACKAGE}'".encode() not in meta or b"application-label:'WVR 6D'" not in meta:
        raise ValueError("Check test package identity")
    print(signed)


if __name__ == "__main__":
    main()
