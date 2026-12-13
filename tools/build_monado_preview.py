#!/usr/bin/env python3
"""Build a local Parallax experiment on the pinned, public CV10 rc.14 preview APK."""

import argparse
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import zipfile

from stage_monado import ANDROID, RUNTIME, RUNTIME_SOURCES, USB


RELEASE_SHA256 = "dd780c9ddc3e54f10218b6b9293b536dab77f8faddaf5afb54b2f2f58d4330c0"
TEST_PACKAGE = "org.cv10.monado.out_of_process.launcher_preview"
CV10_HOST_SOURCES = ("Cv10KitActivity.java", "Cv10KitTrackingService.java")
NATIVE_LIBRARIES = ("libmonado-service.so", "libopenxr_monado.so")
ORIGINAL_DEPENDENCIES = (
    "Cv10KitAssets.java", "Cv10KitCamera.java", "Cv10KitHands.java", "Cv10KitSlam.java",
)


def run(*args):
    subprocess.run([str(arg) for arg in args], check=True)


def replace_label(data):
    for encoding in ("utf-8", "utf-16le"):
        data = data.replace("Monado CV10".encode(encoding), "Parallax XR".encode(encoding))
    return data


def stage_java(project, upstream, tools, output):
    tree = output / "source"
    java = tree / ANDROID
    package = java / RUNTIME
    package.mkdir(parents=True, exist_ok=True)
    for name in CV10_HOST_SOURCES:
        shutil.copyfile(upstream / name, package / name)
    run("git", "-C", tree, "apply", "--include=*.java", project / "patches/monado-parallax-runtime.patch")
    for name in ORIGINAL_DEPENDENCIES:
        shutil.copyfile(tools / "java" / name, package / name)
    source = project / "app/src/main/java"
    for namespace, names in ((RUNTIME, RUNTIME_SOURCES), (USB, ("FrameAssembly.java", "LocatorVideo.java"))):
        target = java / namespace
        target.mkdir(parents=True, exist_ok=True)
        for name in names:
            shutil.copyfile(source / namespace / name, target / name)
    return java


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("preview_apk", type=Path)
    parser.add_argument("--native-libraries", type=Path, help="Directory with both rebuilt ARM64 runtime libraries")
    args = parser.parse_args()
    project = Path(__file__).resolve().parent.parent
    toolchain = project / ".toolchain"
    tools = toolchain / "monado-tools"
    upstream = toolchain / "upstream"
    with args.preview_apk.open("rb") as archive:
        if hashlib.file_digest(archive, "sha256").hexdigest() != RELEASE_SHA256:
            parser.error("Expected the public Monado CV10 rc.14 ARM64 preview APK")
    native = {}
    if not args.native_libraries:
        args.native_libraries = project / "app/build/monado-native/package"
    for library in NATIVE_LIBRARIES:
        binary = args.native_libraries / library
        if not binary.is_file():
            parser.error(f"Missing rebuilt library {binary}")
        data = binary.read_bytes()
        if data[:6] != b"\x7fELF\x02\x01" or data[18:20] != b"\xb7\x00":
            parser.error(f"Expected a little-endian ARM64 ELF library in {binary}")
        native[f"lib/arm64-v8a/{library}"] = data
    # Old kit drivers interpret any nonzero pose type as measured XYZ.
    if b"Huawei CV10 optical kit %s controller" not in native["lib/arm64-v8a/libmonado-service.so"]:
        parser.error("Rebuild monado-service with the optical kit patch before packaging")

    output = project / "app/build/monado-preview"
    output.mkdir(parents=True, exist_ok=True)
    javac = next((toolchain / "jdk17").glob("*/bin/javac.exe"))
    java = javac.with_name("java.exe")
    platform = tools / "sdk/platforms/android-35/android.jar"
    build = next((toolchain / "build36").rglob("aapt2.exe")).parent
    opencv = toolchain / "opencv"
    source = stage_java(project, upstream, tools, output)
    classes = output / "classes"
    classes.mkdir(exist_ok=True)
    run(javac, "--release", "17", "-encoding", "UTF-8", "-classpath", f"{platform}{os.pathsep}{opencv / 'classes.jar'}",
        "-d", classes, *sorted(source.rglob("*.java")))
    dex_archive = output / "patch.zip"
    run(java, "-cp", build / "lib/d8.jar", "com.android.tools.r8.D8", "--lib", platform, "--min-api", 28,
        "--output", dex_archive, *sorted(classes.rglob("*.class")), opencv / "classes.jar")
    replacement = output / "replacement.dex"
    with zipfile.ZipFile(dex_archive) as patch:
        replacement.write_bytes(patch.read("classes.dex"))

    jars = os.pathsep.join(str(tools / "tools" / name) for name in ("dexlib2.jar", "guava.jar", "jsr305.jar"))
    run(javac, "-cp", jars, "-d", output, project / "tools/RetainMonadoDex.java")
    removed = ["L" + RUNTIME.as_posix() + "/" + Path(name).stem
               for name in (*CV10_HOST_SOURCES, *RUNTIME_SOURCES, *ORIGINAL_DEPENDENCIES)]
    unsigned = output / "preview-unsigned.apk"
    with zipfile.ZipFile(args.preview_apk) as original, zipfile.ZipFile(unsigned, "w") as result:
        dex_count = 0
        for entry in original.infolist():
            name = entry.filename
            if re.fullmatch(r"META-INF/(MANIFEST[.]MF|[^/]+[.](RSA|SF|DSA|EC))", name, re.IGNORECASE):
                continue
            data = native.pop(name) if name in native else original.read(entry)
            if re.fullmatch(r"classes[0-9]*[.]dex", name):
                dex_count += 1
                before, after = output / name, output / ("retained-" + name)
                before.write_bytes(data)
                run(java, "-cp", f"{output}{os.pathsep}{jars}", "RetainMonadoDex", before, after, replacement, *removed)
                data = after.read_bytes()
            elif name == "resources.arsc":
                data = replace_label(data)
            result.writestr(name, data, compress_type=entry.compress_type)
        if dex_count != 3:
            raise RuntimeError(f"Expected three original dex files, found {dex_count}")
        if native:
            raise RuntimeError(f"Native libraries missing from the original APK: {', '.join(native)}")
        result.writestr("classes4.dex", replacement.read_bytes(), compress_type=zipfile.ZIP_DEFLATED)
        for library in ("libopencv_java4.so", "libc++_shared.so"):
            name = f"lib/arm64-v8a/{library}"
            if name in original.namelist():
                raise RuntimeError(f"Unexpected existing {name}")
            result.write(opencv / library, name)

    aligned = output / "preview-aligned.apk"
    signed = output / "Parallax-Monado-preview.apk"
    run(build / "zipalign.exe", "-f", "-P", "16", "4", unsigned, aligned)
    signer = build / "lib/apksigner.jar"
    run(java, "-jar", signer, "sign", "--ks", toolchain / "parallax-debug.keystore", "--ks-pass", "pass:android",
        "--key-pass", "pass:android", "--out", signed, aligned)
    run(java, "-jar", signer, "verify", signed)
    badging = subprocess.check_output([str(build / "aapt2.exe"), "dump", "badging", str(signed)],
                                      encoding="utf-8", errors="replace")
    if f"package: name='{TEST_PACKAGE}'" not in badging:
        raise RuntimeError("Unexpected package ID; refuse to use this as a parallel preview")
    print(signed)


if __name__ == "__main__":
    main()
