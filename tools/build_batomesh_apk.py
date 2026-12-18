"""Build, Test (JUnit), DEX (Google D8), Package (aapt2), Align & Sign BatoMesh APK on Android ARM64."""

from __future__ import annotations

import math
import shutil
import struct
import subprocess
import zipfile
import zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
WORKSPACE = ROOT.parent
TOOLCHAIN = WORKSPACE / ".android_toolchain"
TC_KOTLIN = TOOLCHAIN / "kotlin"
TC_DEPS = TOOLCHAIN / "omni_deps"
AAPT2_BIN = "/data/data/com.vscodroid/pc/usr/bin/aapt2"
BUILD_DIR = ROOT / ".local_build"


def _png_chunk(ctype: bytes, payload: bytes) -> bytes:
    crc = zlib.crc32(ctype + payload) & 0xFFFFFFFF
    return struct.pack(">I", len(payload)) + ctype + payload + struct.pack(">I", crc)


def generate_batomesh_icon(out_path: Path, size: int = 192) -> None:
    rows = bytearray()
    cx = cy = (size - 1) / 2.0
    r_corner = size * 0.22
    pad = size * 0.04
    inner_half = size / 2.0 - pad

    for y in range(size):
        rows.append(0)
        dy = y - cy
        for x in range(size):
            dx = x - cx
            qx = abs(dx) - (inner_half - r_corner)
            qy = abs(dy) - (inner_half - r_corner)
            sd_box = math.hypot(max(qx, 0.0), max(qy, 0.0)) + min(max(qx, qy), 0.0) - r_corner
            if sd_box > 1.0:
                rows.extend((0, 0, 0, 0))
                continue

            r, g, b, a = 15, 23, 42, 255  # Glacier Slate #0F172A
            dist = math.hypot(dx, dy)
            # Signal Amber outer radar ring
            if abs(dist - size * 0.36) < size * 0.03:
                r, g, b = 245, 158, 11  # #F59E0B
            # Inner Clear Emerald mesh node
            if dist <= size * 0.12:
                r, g, b = 16, 185, 129  # #10B981
            # Mountain peak silhouette chevron
            if dy > -size * 0.18 and dy < size * 0.22 and abs(dx) < (dy + size * 0.20) * 0.85:
                if abs(abs(dx) - (dy + size * 0.18) * 0.72) < size * 0.035:
                    r, g, b = 248, 250, 252
            if sd_box > 0.0:
                a = max(0, min(255, int(255 * (1.0 - sd_box))))
            rows.extend((r, g, b, a))

    ihdr = struct.pack(">IIBBBBB", size, size, 8, 6, 0, 0, 0)
    idat = zlib.compress(bytes(rows), 9)
    png = b"\x89PNG\r\n\x1a\n" + _png_chunk(b"IHDR", ihdr) + _png_chunk(b"IDAT", idat) + _png_chunk(b"IEND", b"")
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_bytes(png)


def run_aapt2(args: list[str]) -> None:
    res = subprocess.run(["pc-run", AAPT2_BIN, "--", *args], capture_output=True, text=True)
    if res.returncode != 0:
        raise RuntimeError(f"aapt2 failed: {res.stdout}\n{res.stderr}")
    # pc-run wraps output in JSON; check exitCode if present
    if '"exitCode": 0' not in res.stdout and '"exitCode":0' not in res.stdout:
        raise RuntimeError(f"aapt2 pc-run error:\n{res.stdout}\n{res.stderr}")


def run_unit_tests() -> None:
    print("[1/6] Compiling & running JUnit unit tests...", flush=True)
    test_dir = BUILD_DIR / "test_out"
    test_dir.mkdir(parents=True, exist_ok=True)
    compiler_cp = ":".join(
        str(TC_KOTLIN / j)
        for j in ("kotlin-compiler-embeddable.jar", "kotlin-stdlib.jar", "kotlin-reflect.jar", "kotlinx-coroutines-core.jar", "annotations.jar")
    )
    pure_kotlin_files = [
        str(p) for p in (ROOT / "app/src/main/kotlin/np/org/batomesh/protocol").glob("*.kt")
    ] + [
        str(p) for p in (ROOT / "app/src/main/kotlin/np/org/batomesh/crypto").glob("*.kt")
    ] + [
        str(ROOT / "app/src/main/kotlin/np/org/batomesh/data/BikramSambat.kt"),
        str(ROOT / "app/src/main/kotlin/np/org/batomesh/data/GeoUtils.kt"),
        str(ROOT / "app/src/main/kotlin/np/org/batomesh/data/NepalCorridors.kt"),
        str(ROOT / "app/src/main/kotlin/np/org/batomesh/transport/OpticalQrBridge.kt"),
    ] + [
        str(p) for p in (ROOT / "app/src/test/kotlin/np/org/batomesh").glob("*.kt")
    ]

    test_jar = test_dir / "batomesh-tests.jar"
    cp = f"{TOOLCHAIN / 'android-35.jar'}:{TC_KOTLIN / 'kotlin-stdlib.jar'}:{TC_KOTLIN / 'junit-console.jar'}"
    subprocess.run(
        [
            "java", "-Xmx1024m", "-cp", compiler_cp,
            "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
            "-no-stdlib", "-no-reflect", "-jvm-target", "17",
            "-classpath", cp,
            "-d", str(test_jar),
            *pure_kotlin_files,
        ],
        check=True,
    )
    subprocess.run(
        [
            "java", "-jar", str(TC_KOTLIN / "junit-console.jar"),
            "execute",
            "--class-path", f"{test_jar}:{TC_KOTLIN / 'kotlin-stdlib.jar'}",
            "--scan-class-path", str(test_jar),
        ],
        check=True,
    )


def build_apk() -> Path:
    if BUILD_DIR.exists():
        shutil.rmtree(BUILD_DIR)
    BUILD_DIR.mkdir(parents=True)

    generate_batomesh_icon(ROOT / "app/src/main/res/mipmap-xxxhdpi/ic_launcher.png", 192)
    run_unit_tests()

    # 2. Compile & link resources with aapt2
    print("[2/6] Compiling Android resources & Manifest with aapt2...", flush=True)
    res_flat = BUILD_DIR / "res.zip"
    gen_dir = BUILD_DIR / "gen"
    gen_dir.mkdir(parents=True)
    res_ap = BUILD_DIR / "resources.ap_"
    run_aapt2(["compile", "--dir", str(ROOT / "app/src/main/res"), "-o", str(res_flat)])
    run_aapt2([
        "link",
        "-I", str(TOOLCHAIN / "android-35.jar"),
        "--manifest", str(ROOT / "app/src/main/AndroidManifest.xml"),
        "--java", str(gen_dir),
        "--min-sdk-version", "26",
        "--target-sdk-version", "36",
        "--version-code", "1",
        "--version-name", "1.0.0",
        "-o", str(res_ap),
        str(res_flat),
    ])

    r_classes_dir = BUILD_DIR / "r_classes"
    r_classes_dir.mkdir()
    r_java_files = [str(p) for p in gen_dir.rglob("*.java")]
    subprocess.run(["javac", "-d", str(r_classes_dir), *r_java_files], check=True)
    r_jar = BUILD_DIR / "r.jar"
    subprocess.run(["jar", "cf", str(r_jar), "-C", str(r_classes_dir), "."], check=True)

    # 3. Compile Kotlin + Jetpack Compose
    print("[3/6] Compiling Kotlin + Jetpack Compose sources (Kotlin 2.3.10 K2)...", flush=True)
    compiler_cp = ":".join(
        str(TC_KOTLIN / j)
        for j in (
            "kotlin-compiler-embeddable.jar",
            "kotlin-stdlib.jar",
            "kotlin-reflect.jar",
            "kotlinx-coroutines-core.jar",
            "annotations.jar",
        )
    )
    dep_jars = sorted(TC_DEPS.glob("*.jar"))
    runtime_cp = [
        str(TOOLCHAIN / "android-35.jar"),
        str(r_jar),
        str(TC_KOTLIN / "kotlin-stdlib.jar"),
        str(TC_KOTLIN / "kotlinx-coroutines-core.jar"),
        str(TC_KOTLIN / "annotations.jar"),
        *[str(j) for j in dep_jars],
    ]
    kt_sources = [str(p) for p in (ROOT / "app/src/main/kotlin").rglob("*.kt")]
    app_jar = BUILD_DIR / "batomesh-app.jar"
    subprocess.run(
        [
            "java", "-Xmx1536m", "-cp", compiler_cp,
            "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
            "-no-stdlib", "-no-reflect", "-jvm-target", "17",
            f"-Xplugin={TC_KOTLIN / 'kotlin-compose-plugin.jar'}",
            "-classpath", ":".join(runtime_cp),
            "-d", str(app_jar),
            *kt_sources,
        ],
        check=True,
    )

    # 4. DEX with Google D8
    print("[4/6] Running Google D8 on BatoMesh + Compose + Coroutines...", flush=True)
    dex_dir = BUILD_DIR / "dex"
    dex_dir.mkdir()
    required_dep_names = [
        "activity-compose.jar",
        "androidx-activity.jar",
        "androidx-core.jar",
        "androidx-fragment.jar",
        "annotation.jar",
        "compose-animation-core.jar",
        "compose-animation.jar",
        "compose-foundation-layout.jar",
        "compose-foundation.jar",
        "compose-material3.jar",
        "compose-runtime-saveable.jar",
        "compose-runtime.jar",
        "compose-ui-geometry.jar",
        "compose-ui-graphics.jar",
        "compose-ui-text.jar",
        "compose-ui-unit.jar",
        "compose-ui.jar",
        "lifecycle-common.jar",
        "lifecycle-runtime.jar",
        "lifecycle-viewmodel.jar",
        "listenablefuture.jar",
        "savedstate.jar",
    ]
    dex_inputs = [
        str(app_jar),
        str(r_jar),
        str(TC_KOTLIN / "kotlin-stdlib.jar"),
        str(TC_KOTLIN / "kotlinx-coroutines-core.jar"),
        *[str(TC_DEPS / n) for n in required_dep_names if (TC_DEPS / n).exists()],
    ]
    subprocess.run(
        [
            "java", "-Xmx1536m", "-cp", str(TOOLCHAIN / "r8.jar"),
            "com.android.tools.r8.D8",
            "--release", "--min-api", "26",
            "--lib", str(TOOLCHAIN / "android-35.jar"),
            "--output", str(dex_dir),
            *dex_inputs,
        ],
        check=True,
    )
    dex_files = sorted(dex_dir.glob("classes*.dex"))
    assert dex_files, "D8 produced no DEX files!"
    print(f"      Generated {len(dex_files)} DEX file(s)", flush=True)

    # 5. Merge resources.ap_ + DEX into 4-byte aligned unsigned APK
    print("[5/6] Packaging 4-byte aligned unsigned APK...", flush=True)
    unsigned_apk = BUILD_DIR / "batomesh-unsigned.apk"
    entries: list[tuple[str, bytes, bool]] = []
    with zipfile.ZipFile(res_ap, "r") as zin:
        for info in zin.infolist():
            data = zin.read(info.filename)
            store = info.filename == "resources.arsc" or info.filename.endswith(".png")
            entries.append((info.filename, data, store))
    for df in dex_files:
        entries.append((df.name, df.read_bytes(), False))

    buf = bytearray()
    central = bytearray()
    for name, data, store in entries:
        name_b = name.encode("utf-8")
        crc = zlib.crc32(data) & 0xFFFFFFFF
        if store:
            method, comp = 0, data
            pad_len = (-(len(buf) + 30 + len(name_b))) % 4
            extra = b"\x00" * pad_len
        else:
            method = 8
            co = zlib.compressobj(9, zlib.DEFLATED, -15)
            comp = co.compress(data) + co.flush()
            extra = b""
        local_off = len(buf)
        buf += struct.pack("<IHHHHHIIIHH", 0x04034B50, 20, 0, method, 0, 0, crc, len(comp), len(data), len(name_b), len(extra))
        buf += name_b + extra + comp
        central += struct.pack("<IHHHHHHIIIHHHHHII", 0x02014B50, 20, 20, 0, method, 0, 0, crc, len(comp), len(data), len(name_b), 0, 0, 0, 0, 0, local_off)
        central += name_b
    cd_off = len(buf)
    buf += central
    buf += struct.pack("<IHHHHIIH", 0x06054B50, 0, 0, len(entries), len(entries), len(central), cd_off, 0)
    unsigned_apk.write_bytes(bytes(buf))

    # 6. Sign with Google apksig (Scheme v1+v2+v3)
    print("[6/6] Signing with Google apksig (v1+v2+v3)...", flush=True)
    ks_path = ROOT / "batomesh-debug.keystore"
    if not ks_path.exists():
        subprocess.run(
            [
                "keytool", "-genkeypair", "-v",
                "-keystore", str(ks_path),
                "-storetype", "PKCS12",
                "-storepass", "batomesh2026",
                "-alias", "batomesh",
                "-keyalg", "RSA", "-keysize", "2048", "-validity", "10000",
                "-dname", "CN=BatoMesh Nepal, OU=FOSS Mesh, O=BatoMesh, L=Kathmandu, C=NP",
            ],
            check=True,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )

    signer_dir = BUILD_DIR / "signer"
    signer_dir.mkdir()
    subprocess.run(
        ["javac", "-cp", str(TOOLCHAIN / "apksig.jar"), "-d", str(signer_dir), str(WORKSPACE / "tools/ApkSignAndVerify.java")],
        check=True,
    )
    debug_apk = ROOT / "app/build/outputs/apk/debug/app-debug.apk"
    release_apk = ROOT / "app/build/outputs/apk/release/app-release.apk"
    debug_apk.parent.mkdir(parents=True, exist_ok=True)
    release_apk.parent.mkdir(parents=True, exist_ok=True)

    res = subprocess.run(
        [
            "java", "-cp", f"{signer_dir}:{TOOLCHAIN / 'apksig.jar'}",
            "ApkSignAndVerify",
            str(unsigned_apk), str(debug_apk), str(ks_path), "batomesh2026", "batomesh",
        ],
        check=True,
        capture_output=True,
        text=True,
    )
    print("     ", res.stdout.strip(), flush=True)
    shutil.copy2(debug_apk, release_apk)
    dl = Path("/sdcard/Download")
    if dl.is_dir():
        shutil.copy2(debug_apk, dl / "BatoMesh-v1.0.0.apk")
    print(f"SUCCESS: {debug_apk} ({debug_apk.stat().st_size / 1024:.1f} KB)", flush=True)
    return debug_apk


if __name__ == "__main__":
    build_apk()
