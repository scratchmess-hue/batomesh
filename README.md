# BatoMesh (बाटोमेश)

**Offline-first, delay-tolerant ("sneakernet") mesh highway, disaster, and trail relay app for Nepal.**

- **100% FOSS / F-Droid Compatible:** Zero Google Play Services, zero Firebase, zero proprietary SDKs, zero cloud servers.
- **Open Wire Protocol (`v1`):** Compact Big-Endian + CBOR binary format (`PROTOCOL.md`) readable by any Android app or roadside microcontroller (ESP32 solar beacons).
- **Cryptographically Verified & E2E Encrypted:** Pure-Kotlin **Ed25519** signatures (survives multi-hop `hopCount` increments) + **X25519 / ChaCha20-Poly1305** private convoy channels.
- **4-Layer Resilient Transport:**
  1. **Native Bluetooth LE** (GATT Server + Advertiser + Scanner + 16-byte service-data beacon + adaptive Highway/Trek duty cycling)
  2. **Wi-Fi Direct (`WifiP2pManager`)** bulk socket sync for checkposts, bus parks, and teahouses
  3. **Optical QR Packet Bridge** (`BATO1:<Base45(Zlib(wire))>`) for radio-free transfer
  4. **2G SOS SMS Composer** (`<160` char coordinate + hazard fallback)
- **Nepal-Ready UX:** Bilingual English / Nepali (Devanagari), dual Gregorian + Bikram Sambat (BS) timestamps, 14 preloaded highways & mountain trails, offline GPS + magnetometer Vector Radar, optional local `.mbtiles`/`.pmtiles` MapLibre loader, and one-tap **Share BatoMesh APK Offline** via `FileProvider`.

## Building from Source

### Standard Gradle
```bash
./gradlew testDebugUnitTest assembleDebug
./gradlew assembleRelease
```

### On-Device ARM64 Toolchain (VSCodroid)
```bash
python3 tools/build_batomesh_apk.py
```

See [PROTOCOL.md](PROTOCOL.md) for the complete byte-level wire specification.
