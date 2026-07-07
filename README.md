# LocShare — E2E Encrypted Location Sharing

**GitHub**: https://github.com/BirdNest055/locshare
**APK**: https://litter.catbox.moe/57nq73.apk (debug-signed, 72h expiry)

## What is this?

A location-sharing app where the server **cannot read your location** — even if fully compromised.

- **End-to-end encrypted** (AES-256-GCM + hash ratchet for forward secrecy)
- **Server is a dumb pipe** — stateless WebSocket relay, zero storage, zero knowledge
- **No accounts** — your identity is a cryptographic keypair on your phone
- **QR-based invites** — share via WhatsApp/SMS, server never sees your social graph
- **Open source** — auditable crypto, reproducible builds

## Architecture

```
Phone A (sender)          Relay Server (Rust)         Phone B (receiver)
  GPS → encrypt → WS ──→  forwards bytes, stores  ←── WS → decrypt → map
                          NOTHING
```

The relay server is ~150 lines of Rust. It has:
- No database
- No user accounts
- No encryption keys
- No message history
- No logs (beyond connection events)
- No knowledge of who is sharing with whom

## Project structure

```
locshare/
├── server/              # Rust relay server
│   ├── Cargo.toml
│   └── src/
│       ├── main.rs      # WebSocket relay (stateless forwarder)
│       ├── rate_limit.rs # Connection + message rate limiting
│       └── jwt.rs       # Google JWT verification (stub for dev)
├── app/                 # Android app (Kotlin)
│   └── src/main/java/io/locshare/
│       ├── crypto/      # AES-256-GCM + hash ratchet + identity
│       ├── network/     # WebSocket relay client
│       ├── location/    # Foreground GPS service
│       ├── ui/          # (layouts in res/layout/)
│       ├── MainActivity.kt   # Share button, QR scan/display
│       └── MapActivity.kt    # Map view for received locations
├── settings.gradle.kts
└── build.gradle.kts
```

## Build

### Server (Rust)
```bash
cd server
cargo build --release
./target/release/locshare-relay  # listens on ws://0.0.0.0:8766
```

### Android app
```bash
export JAVA_HOME=/path/to/jdk21
export ANDROID_HOME=/path/to/android-sdk
./gradlew :app:assembleDebug
# APK at app/build/outputs/apk/debug/app-debug.apk
```

## Crypto design

| Component | Algorithm |
|-----------|-----------|
| Encryption | AES-256-GCM (96-bit random nonce) |
| Forward secrecy | Hash ratchet (HKDF-SHA256 per message) |
| Identity | EC keypair (secp256r1, dev; Ed25519/X25519 in production) |
| Recovery | 8-word mnemonic phrase |
| Invite | `locshare://invite?ch=<channel>&k=<session_key>` (shared via QR/WhatsApp) |

### Hash ratchet
Each message uses a different key:
```
key_0 = random session key
key_1 = HMAC-SHA256(key_0, "ratchet")
key_2 = HMAC-SHA256(key_1, "ratchet")
...
```
After encrypting/decrypting, the old key is zeroed. Compromising the current key reveals only the current message — past messages used keys that no longer exist.

## Dev mode limitations

- No Google Play Billing (subscription validation is a stub)
- No Android Keystore (keys are in-memory, not hardware-backed)
- Relay URL hardcoded to `ws://10.0.2.2:8766` (Android emulator → host localhost)
- No TLS (use `wss://` in production)
- No safety number verification UI
- Identity is regenerated on each app launch (no persistence yet)

## License

BSL (Business Source License) — source is auditable, production deployment requires a license.
