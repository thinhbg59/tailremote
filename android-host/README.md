# TailRemote Host for Android

The standalone `com.tailremote.host` APK runs alongside the Android Viewer. It serves the shared `web/` viewer and supports one active WebRTC peer. The host uses the Android WebRTC SDK with MediaProjection, hardware H.264 when supported and a VP8 fallback. It does not use the desktop TailRTC native build.

## Build and install

Use JDK 17, Gradle 8.5 and Android SDK 34. Set `ANDROID_HOME` to the SDK directory, then run from the repository root.

```sh
gradle :android-host:testDebugUnitTest :android-host:packageAndroidHost
adb -s DEVICE_SERIAL install -r dist/android-host/TailRemote-android-host.apk
```

The debug APK supports Android 8.0 and newer. The optional accessibility service must be enabled manually on the host phone. No root or USB connection is required to run a session.

## Connect

1. Open **TailRemote Host**. Select a private IPv4 address on Wi-Fi or a VPN such as Tailscale. Use **Làm mới danh sách mạng** after changing networks.
2. Leave **Cho phép điều khiển** off for view-only sharing. For remote control, enable TailRemote Host in Android Accessibility settings, return to the app and turn the switch on for this session.
3. Tap **Bắt đầu chia sẻ**, allow notifications for the stop shortcut, and approve Android's screen-sharing prompt.
4. Open the displayed HTTP URL from a browser or scan the QR code with TailRemote Viewer. Enter the eight-character code displayed on the phone. The QR contains only the URL. The Host screen is protected from capture, so switch to the app you want to share if the viewer is blank.
5. Tap or click to interact. Drag to swipe and hold before releasing for a long press. Gestures are replayed on release as straight paths. The toolbar has Back, Home and Recents buttons. Escape, Home and F3 also work.
6. Stop with **Dừng chia sẻ** in the app or notification. Turning off the display also ends sharing. Closing a viewer leaves the host available for reconnection. A new host session generates a new code and invalidates previous cookies.

## Limits and verification

- Use a trusted private LAN or an encrypted VPN. Direct mode uses **HTTP on TCP 7443** for the UI, authentication and SDP. Never forward this port to the public internet. Media and input use WebRTC with dynamically selected UDP ports. Network selection binds the HTTP listener. WebRTC can negotiate another reachable local interface.
- The session shares the full screen, up to 1920 × 1080 in landscape or the portrait equivalent, preserving aspect ratio. Orientation changes resize the capture. Protected windows may be blank. There is no remote unlock, unattended startup, audio, general keyboard input, clipboard or file transfer.
- To smoke test, check that unauthenticated status requests return 401, connect from another device, rotate the phone, test view-only and control separately, stop sharing while connected, and reconnect with a fresh code. Confirm that the original Android Viewer can still be installed alongside the Host.
