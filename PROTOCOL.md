# BatoMesh Open Wire Protocol (`v1` / `0x01`)

BatoMesh is an open, zero-dependency, delay-tolerant ("store-carry-forward" DTN) mesh protocol designed for highways, mountain trails, and disaster zones in Nepal. Any Android app or roadside microcontroller (e.g., ESP32 solar beacon) can parse, verify, and relay public BatoMesh packets.

## 1. Packet Binary Layout

All multi-byte integers are **Big-Endian (Network Byte Order)**.
Maximum single-burst BLE packet size: **220 bytes** (header + payload + signature).
Fixed overhead = **138 bytes** (`74`-byte header + `64`-byte Ed25519 signature), leaving up to **82 bytes** for compact CBOR/UTF-8 payload in a single BLE GATT/advertisement burst (with optional multi-chunk framing for larger payloads).

| Offset | Size (bytes) | Field | Type | Description |
|---:|---:|---|---|---|
| `0` | `1` | `version` | `uint8` | Protocol version (`0x01`). |
| `1` | `16` | `packetId` | `bytes[16]` | Truncated SHA-256 of `payload \|\| timestampUtc \|\| authorPubKey` (O(1) deduplication). |
| `17` | `1` | `packetType` | `uint8` | `0x01` ROAD_HAZARD, `0x02` CONVOY_CHAT, `0x03` SOS_BEACON, `0x04` WEATHER_TRAIL, `0x05` SYNC_DIGEST, `0x06` CORROBORATION. |
| `18` | `4` | `channelId` | `bytes[4]` | `0x00000000` for Open Public Mesh, or `SHA-256("batomesh-ch:" + passphrase)[0..4]` for Private Convoy Channels. |
| `22` | `32` | `authorPubKey` | `bytes[32]` | Ed25519 public key (32 bytes, raw). |
| `54` | `8` | `timestampUtc` | `int64` | Unix epoch seconds (UTC). |
| `62` | `4` | `latE6` | `int32` | Latitude in microdegrees (`degrees * 1_000_000`). |
| `66` | `4` | `lonE6` | `int32` | Longitude in microdegrees (`degrees * 1_000_000`). |
| `70` | `2` | `altitudeM` | `int16` | Elevation in meters above sea level (`-32768..32767`). |
| `72` | `1` | `ttlHours` | `uint8` | Expiry duration in hours (`6` traffic, `24` landslide, `72` SOS). |
| `73` | `1` | `hopCount` | `uint8` | Mutable hop counter incremented by each relay (`0..maxHops`). **Excluded from signature.** |
| `74` | `1` | `maxHops` | `uint8` | Maximum allowed hops (default `12`). |
| `75` | `2` | `payloadLen` | `uint16` | Length `N` of `payload` in bytes (`0..65535`). |
| `77` | `N` | `payload` | `bytes[N]` | Deterministic CBOR map (public) or ChaCha20-Poly1305 ciphertext (private convoy). |
| `77+N` | `64` | `signature` | `bytes[64]` | Ed25519 signature over `signedBytes` (see below). |

### Signed Region (`signedBytes`)
To allow `hopCount` to increment on each relay without invalidating the author's signature, the Ed25519 signature covers:
```
version (1B) || packetId (16B) || packetType (1B) || channelId (4B) ||
authorPubKey (32B) || timestampUtc (8B) || latE6 (4B) || lonE6 (4B) ||
altitudeM (2B) || ttlHours (1B) || maxHops (1B) || payloadLen (2B) || payload (NB)
```
Total signed header = `76` bytes + `N` payload bytes.

## 2. Deterministic CBOR Payload Keys (Public Packets)

Public packets (`channelId == 0x00000000`) encode a compact CBOR map with short integer or 1-char keys:
- `"h"` (`uint8`): Hazard/Category code (`1` Landslide/Pahiro, `2` Traffic Block, `3` Bridge/Flood, `4` Cleared, `5` Fuel/EV Open, `6` SOS, `7` Weather/Trail, `8` Chat/Note)
- `"s"` (`uint8`): Road passability (`0` Unknown, `1` BLOCKED_ALL, `2` TWO_WHEELER_OK, `3` ONE_WAY, `4` CLEARED)
- `"c"` (`tstr`): Corridor ID (e.g., `"PRITHVI"`, `"BP"`, `"EBC"`, `"ABC"`)
- `"n"` (`tstr`): Short UTF-8 note (English/Nepali)
- `"a"` (`tstr`, optional): Author display alias
- `"ref"` (`bstr`, optional): 16-byte referenced `packetId` for `CORROBORATION`

## 3. Private Convoy Channel Encryption (`channelId != 0x00000000`)

1. Derive `channelId = SHA-256("batomesh-ch:" || passphrase)[0..4]` and `channelKey = SHA-256("batomesh-key:" || passphrase)[0..32]`.
2. For 1-to-1 or group ephemeral key exchange, `X25519(myPriv, peerPub)` -> `HKDF/SHA-256` -> 32-byte symmetric key.
3. Encrypt CBOR payload using **ChaCha20-Poly1305 (RFC 8439)**:
   - `nonce` (12 bytes): random or `packetId[0..12]`
   - `AAD`: `version || packetId || channelId || authorPubKey || timestampUtc`
   - Wire `payload`: `nonce (12B) || ciphertext (M B) || poly1305_tag (16B)`
4. Public relay nodes still verify the outer Ed25519 `signature`, enforce `hopCount < maxHops`, and blindly store-carry-forward the encrypted packet.

## 4. BLE Service UUID & 16-Byte Advertisement Beacon

- **GATT Service UUID:** `B4700001-4E50-4D45-5348-000000000001` ("BATO-NP-MESH-1")
- **Characteristics:**
  - `B4700002-4E50-4D45-5348-000000000001` (`READ | NOTIFY`): Inventory Digest (`SYNC_DIGEST`)
  - `B4700003-4E50-4D45-5348-000000000001` (`WRITE | WRITE_NO_RESPONSE`): Packet Push / Delta Pull
- **Service Data (16 bytes):**
  - `[0]` `0x01` (protocolVersion)
  - `[1]` Flags: bit 0 = `activeSosFlag`, bit 1 = `highwayFastPass`
  - `[2..9]` `inventoryHash` (8-byte XOR/SHA-256 summary of cached non-expired `packetId`s)
  - `[10..11]` `cachedCount` (`uint16`)
  - `[12..15]` `nodeShortId` (`authorPubKey[0..4]`)

## 5. Digest Delta Sync & Anti-Abuse

- **Delta Sync:** Peers exchange a compact `SyncDigest` (`cachedCount` + list of 16-byte `packetId`s or 8-byte truncated IDs). Only missing packets are transferred.
- **Anti-Spam:**
  - Sliding-window rate limit per `authorPubKey` (default: max 12 packets / 5 minutes on `OPEN` mesh).
  - Lightweight Hashcash PoW check on `OPEN` public packets: `SHA-256(packetId || nonce)` leading zero bits (configurable, default 0–8 bits).
- **Optical QR Bridge:** `BATO1:` + `Base45(Zlib(wireBytes))`
- **2G SMS Fallback:** `BATO! <TYPE> <LAT>,<LON> <ALT>m <CORRIDOR> <STATUS> <NOTE>` (< 160 chars)
