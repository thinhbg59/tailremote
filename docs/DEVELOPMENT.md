# Development, Packaging & Testing

This document covers building TailRemote from source, signing/notarizing macOS releases, and running end-to-end tests.

---

## Build from Source

### Android host
The [standalone Android Host](../android-host/README.md) shares the phone screen with the web viewer. Build its debug APK with `gradle :android-host:packageAndroidHost`. The output is `dist/android-host/TailRemote-android-host.apk`.

### Android viewer
The Android module is a small native WebView shell around the existing TailRemote WebRTC viewer. It keeps the viewer implementation shared with the web client while adding a saved host URL, Android fullscreen handling, file chooser support, downloads, and touch-friendly WebView configuration.

Requirements are Android SDK 34, JDK 17, and a connected device with USB debugging enabled:

```sh
export JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-17.jdk/Contents/Home
export ANDROID_HOME=/path/to/Android/sdk
gradle :android:assembleDebug
adb install -r android/build/outputs/apk/debug/android-debug.apk
```

Launch `TailRemote` on the device, enter the host URL shown by the desktop host, and tap **Connect**. The last eight host URLs are saved locally and can be selected again from **Host gần đây**. The URL field also includes **Dán** and **Xóa** actions. During a session, the vertical upload and download buttons open the Android file picker or host file browser. Uploads go to the host's Downloads folder. The browser shows standard folder and MIME-aware file icons, supports `/Volumes` for mounted external drives, and downloads selected files to Android with their original names and formats. The Android app uses the existing web viewer, so host-side WebRTC signaling and input behavior stay in one code path.

### macOS
Requires Xcode Command Line Tools (Swift 5.10+) on Apple Silicon (macOS 13.0+):

```sh
./macos/install.sh
open ~/Applications/TailRemote.app
```

This builds `TailRemote.app`, installs it to `~/Applications/TailRemote.app`, and symlinks the CLI to `/opt/homebrew/bin/tailremote`.

Settings are persisted in `~/Library/Application Support/TailRemote/settings.json`.

### Windows
Requires CMake 3.24+ and Visual Studio 2022 Build Tools. See [windows/README.md](../windows/README.md) for full Windows setup and build instructions:

```powershell
.\windows\build.ps1 -Architecture x64
```

### Omarchy / Arch Linux
Requires CMake, Ninja, GCC, `wayland`, `wayland-protocols`, `libpipewire`, `wl-clipboard`, and `curl`:

```sh
./tailrtc/scripts/build_mbedtls_min.sh
cmake -S linux -B linux/build -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build linux/build
ctest --test-dir linux/build --output-on-failure
```

### Slim WebRTC Source Build (macOS Benchmark / Receiver Harness Only)
Production macOS, Windows, and Linux builds use the in-tree C `tailrtc/` engine. If you want to run the macOS head-to-head `MediaTransport` benchmark against libwebrtc M158 as a reference receiver:

```sh
# macOS: build slim WebRTC.xcframework for the reference receiver / benchmark harness
./scripts/webrtc/build-macos.sh
TAILREMOTE_WEBRTC_LOCAL_PATH=/path/to/WebRTC.xcframework swift test --package-path macos
```

---

## Packaging & Notarization (macOS Release)

To build a signed `.dmg` and `.zip` for distribution (requires a `Developer ID Application` certificate):

```sh
# One-time setup for Apple notarization credentials
xcrun notarytool store-credentials tailremote \
  --apple-id <your-apple-id> \
  --team-id <YOUR_TEAM_ID> \
  --password <app-specific-password>

# Build, sign with hardened runtime, notarize, and staple
NOTARY_PROFILE=tailremote ./macos/release.sh
```

Output artifacts are written to `macos/dist/`.

---

## End-to-End Tests

With a virtual display active on macOS, run the visual input fixture on the host:

```sh
swift tests/e2e/input-fixture.swift
```

On the viewer machine (Chrome + Node.js 22+):

```sh
HEADED=1 node tests/e2e/viewer.mjs "$HOST_URL/display/virtual" --fixture
```
