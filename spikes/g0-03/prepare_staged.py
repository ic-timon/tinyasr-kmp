#!/usr/bin/env python3
"""Prepare an alternate scratch fixture for G0-03 staging/sidecar experiments.

This is not the selected production build or an approved architecture change.
"""
import argparse
import shutil
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def replace_once(text, old, new):
    if text.count(old) != 1:
        raise ValueError(f"fixture changed: expected one {old!r}")
    return text.replace(old, new, 1)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("destination", type=Path)
    args = parser.parse_args()
    root = args.destination
    # Refuse existing directories rather than overwriting developer work.
    shutil.copytree(ROOT / "producer", root)

    plugin = root / "bridge-build/plugin.yaml"
    text = plugin.read_text()
    start, end = text.index("  resources:"), text.index("  cinteropDefinitions:")
    text = text[:start] + text[end:]
    text = replace_once(text, "  android:\n", "  androidStage:\n")
    text = replace_once(text, "      mode: android\n      outputDir: ${taskOutputDir}/resources",
        "      mode: android-stage\n      outputDir: ${module.rootDir}/jniLibs")
    text = replace_once(text, "  wasm:\n", "  wasmStage:\n")
    text = replace_once(text, "      mode: wasm\n      outputDir: ${taskOutputDir}/resources",
        "      mode: wasm\n      outputDir: ${module.rootDir}/resources@wasmJs")
    plugin.write_text(text + "commands:\n  - androidStage\n  - wasmStage\n")

    script = root / "native/build.sh"
    text = replace_once(script.read_text(), "  android)", "  android|android-stage)")
    text = replace_once(text, '    ndk="$ANDROID_NDK_HOME',
        '    if [[ "$mode" = android ]]; then android_output="$output/jni"; else android_output="$output"; fi\n'
        '    ndk="$ANDROID_NDK_HOME')
    script.write_text(text.replace("$output/jni/$abi", "$android_output/$abi"))

    # A separate local resource JAR proves a possible explicit browser asset
    # delivery contract without claiming resources enter the Kotlin Wasm Klib.
    sidecar_plugin = root / "web-assets-build"
    shutil.copytree(root / "desktop-build", sidecar_plugin)
    plugin_file = sidecar_plugin / "plugin.yaml"
    text = plugin_file.read_text().replace("  desktop:", "  wasm:").replace(
        "mode: desktop", "mode: wasm").replace("tasks.desktop", "tasks.wasm")
    plugin_file.write_text(text)
    sidecar = root / "g0-web-assets"
    (sidecar / "src").mkdir(parents=True)
    (sidecar / "module.yaml").write_text(
        (root / "g0-desktop-runtime/module.yaml").read_text().replace("desktop-build", "web-assets-build"))
    (sidecar / "src/AssetMarker.kt").write_text("package spike.webassets\npublic object AssetMarker\n")
    project = root / "project.yaml"
    text = replace_once(project.read_text(), "  - g0-desktop-runtime",
        "  - g0-desktop-runtime\n  - g0-web-assets\n  - web-assets-build")
    project.write_text(replace_once(text, "  - ./desktop-build", "  - ./desktop-build\n  - ./web-assets-build"))


if __name__ == "__main__":
    main()
