# FountainQR

[![CI](https://github.com/Robinrocker/fountainqr-android/actions/workflows/ci.yml/badge.svg)](https://github.com/Robinrocker/fountainqr-android/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/Robinrocker/fountainqr-android)](https://github.com/Robinrocker/fountainqr-android/releases/latest)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

> Air-gapped animated QR fountain-code (Luby Transform) file/text transmitter & offline CameraX + ZXing receiver
>
> 气隙动态二维码喷泉码（LT Code）传文件终端：漏扫/遮挡高达 75% 帧仍可自动信念传播无损还原

## Screenshot / 真机实拍

<p align="center">
  <img src="docs/screenshot.png" alt="FountainQR Screenshot" width="320" />
</p>

## Highlights / 核心特性

- **Luby Transform Fountain Codes**: Infinite XOR droplet stream (FQ1:) with Belief Propagation peeling decoder & CRC-32 verification (recovers even under 50–75% frame drop).
- **Rust QR Matrix Renderer + Offline CameraX/ZXing**: 100% offline animated QR playback (2–12 FPS) and real-time camera decoding with BitTorrent-style block matrix.
- **Drop-Rate Simulation Lab**: Stress-test 0–60% random frame drops directly on-device.
- **Ultra-light R8 Release**: Only **3.43 MB** (`arm64-v8a`).

## Download / 下载安装

Download the signed, R8-minified `arm64-v8a` APK directly from **[Releases](https://github.com/Robinrocker/fountainqr-android/releases/latest)** (Android 10+ / API 29+).

## Architecture / 架构说明

- `rust-core/` — Pure Rust computation/DSP/crypto engine compiled to `arm64-v8a` JNI library (`libfountainqr_core.so`) with host unit tests (`cargo test`).
- `android-app/` — Native Android Jetpack Compose + Material 3 UI with automatic Demo Mode fallback when the native `.so` is absent.
- `CONTRACT.md` — Shared JNI method signatures and binary/JSON data layout.
- `scripts/` — Cross-compilation helper script for `aarch64-linux-android`.

## Build from Source / 从源码构建

```bash
# 1. Test Rust core
cd rust-core && cargo test

# 2. Cross-compile arm64-v8a .so (requires Android NDK & aarch64-linux-android target)
rustup target add aarch64-linux-android
cargo ndk -t arm64-v8a -o ../android-app/app/src/main/jniLibs build --release

# 3. Build Android APK
cd ../android-app
./gradlew :app:testDebugUnitTest :app:assembleRelease
```

## License

MIT License — see [LICENSE](LICENSE).