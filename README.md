# Marionette for Android

Marionette for Android is a remote desktop viewer for Android phones and tablets. It is built first
for the Screen Sharing server that every Mac has, and it also connects to other VNC servers.

It is an independent, unofficial port of [Marionette](https://github.com/TuringSoftware/Marionette),
the iPhone and iPad app by Turing Software. Much of the code is ported from that app, and each ported
file says so. This project is not made, checked or endorsed by Turing Software. It has its own
package id (`com.itsmatin.marionette.android`), icon and colours.

<p>
  <img src="docs/images/library.png" alt="The library with the demo computer and a saved VNC computer" width="200">
  <img src="docs/images/connect-without-encryption.png" alt="The Connect Without Encryption dialog on first contact with a plain VNC server" width="200">
  <img src="docs/images/not-secure.png" alt="A plain VNC session with the Not Secure banner and the control strip" width="200">
</p>
<img src="docs/images/demo-landscape.png" alt="The demo computer in landscape, with the control strip docked at the side" width="600">

## Features

What works today:

- **Mac Screen Sharing.** Account login with Apple's SRP (type 36), then an encrypted session
  (Apple's "Standard" mode, Full quality). Session select: ask the person at the Mac to share, or log
  in as yourself. Display layouts, choice of display, cursor shapes and a heartbeat. All of it is
  Kotlin on `javax.crypto`, with no native crypto library.
- **Plain VNC** to any other server (for example TigerVNC or a Linux desktop), through LibVNCClient
  built with the NDK. Security types None and VNC Authentication. Encodings CopyRect, ZRLE, Zlib,
  Hextile and Raw, and pointer shapes (RichCursor and XCursor).
- **Connection ladder with strict security rules.** The app tries the Mac protocol first and steps
  down to plain VNC only when that is safe:
  - A server whose first words say "not a Mac" goes to plain VNC.
  - A failed SRP server proof stops the connection.
  - A saved password never goes to the plain VNC rung, except on first contact with a server that
    said it is not a Mac.
  - After a computer proved its identity or had an encrypted session, the app will not connect to
    it without encryption.
  - A Mac is also known by the SRP group it proved. If such a login does not lead to an encrypted
    session, the connection stops.
- **Input.** Touch mode (the finger is the pointer) and Trackpad mode (relative pointer, with a
  speed setting). Tap to click, double tap for a double click, long press for a right click or a
  drag (with a short vibration), two-finger tap for a right click, two-finger scroll with natural
  scrolling. A one-time card explains the gestures. In trackpad mode, when the server sends no
  pointer shape and does not draw its own pointer, a black and white arrow marks the pointer.
- **Loupe and edge auto-pan.** In touch mode, a long press shows a round loupe above the finger with
  the picture under it at twice its scale and a cross on the pixel a click goes to. When a held
  drag comes within 44dp of an edge of a zoomed picture, the picture moves (up to 900dp a second)
  so the drag can go past what is in view.
- **Keyboard.** The system keyboard with a key bar: latching ⌘ ⌥ ⌃ ⇧ (tap once for the next key,
  twice to lock), Esc, Tab and arrows. A hardware keyboard works without the soft keyboard. A
  shortcut menu sends common Mac shortcuts.
- **Zoom.** Pinch zooms the local picture (it is never sent to the remote computer). Zoom modes Fit,
  Fill and Actual Size. A two-finger double tap zooms in and back. A zoomed picture can be flung. A
  small chip shows the zoom level when you change it. The keyboard covers the picture and does not
  change its scale.
- **Full screen and a movable control strip.** The system bars hide during a session. The control
  strip is a Material 3 floating toolbar that docks next to the picture, not over it. Drag its grip
  to any edge, or pick the edge in More > Controls Position. It folds to a small handle. What does
  not fit goes into More. When a Mac has more than one display, a display button on the strip shows
  which one is in view and switches between them.
- **Tablets and foldables.** On a window at least 840dp wide and 480dp high, the strip's buttons
  get a short label. A fold or hinge that splits the window keeps the strip and its handle on one
  half.
- **Connection readout.** More > Connection shows screen updates a second and, on plain VNC, the
  round trip (measured with a one-pixel request after 1 s of quiet). When nothing at all comes from
  the computer for 6 s, a "Weak Connection" mark comes onto the strip and a dot onto the folded
  handle, and More hides the old round trip. Nothing is measured in the background or in the demo.
- **Clipboard.** Modes When You Paste (the default), Automatically and Off. On plain VNC sessions,
  text goes both ways. On Mac sessions, Paste types the text, because Apple's clipboard messages are
  not ported yet. "Automatically" sends copies only on encrypted sessions that carry a clipboard, so
  today it works like When You Paste. Paste can also type the saved login password.
- **Saved passwords** are encrypted with an AES-256-GCM key in Android Keystore (StrongBox when the
  device has one). "Require Screen Lock" puts a password behind a second key that needs your
  fingerprint, face or screen lock. Changing a computer's address forgets its password.
- **Discovery** of `_rfb._tcp` services on the local network, in an "On This Network" section. Add a
  found computer with one tap. Handles the Android 17 local network permission.
- **Library** of saved computers with a thumbnail of the last frame, "Connected 5 minutes ago",
  Edit, Duplicate and Delete. A green dot on the thumbnail marks a saved computer that was found
  on this network. The editor reads `user@host:port`, `vnc://` and `[IPv6]:port`.
- **Recovery.** Errors with actions (Try Again, Edit Password, Help, Open Settings). Automatic reconnect
  (4 tries). A session ends cleanly after about 25 s in the background and reconnects when you
  return.
- **Demo computer.** Type the address `demo`, or tap "Try the Demo" in an empty library. It shows
  what you type, click and scroll, with no network.

Not yet (planned for a later version, see [docs/SPEC.md](docs/SPEC.md), section 8):

- High Performance mode (video over SRTP, virtual displays sized to the device) and sound.
- Adaptive quality, so slow networks and the internet are slow today.
- SSH tunnel, SSH keys and known hosts.
- File transfer and file drag and drop.
- Apple's clipboard messages on Mac sessions, and the extended (UTF-8) VNC clipboard.
- Mac trackpad gestures forwarded to the Mac, and scroll momentum.
- The round trip on Mac sessions: Apple's protocol gives no way to measure it.
- The on-screen Mac keyboard and trackpad deck, and mouse or stylus with pointer capture.
- Two displays at once, external displays, curtain mode and HDR.
- More than one session at a time.
- TLS for plain VNC (VeNCrypt, Anonymous TLS) and the Tight encoding.

## Security notes

- **Mac sessions are encrypted.** After the SRP login, all traffic goes through Apple's record layer
  (AES-128-CBC with a SHA-1 check per record), and input events are encrypted too. The SRP login
  also proves that the computer knows your account password.
- **Plain VNC sessions are not encrypted.** Others on the network can see the screen and what you
  type. VNC Authentication does not prove which computer answered, and its challenge response can
  be cracked offline. Use plain VNC only on a network you trust.
- **First contact.** Before the first session with a computer that would not be encrypted, the app
  shows "Connect Without Encryption?" and sends nothing, the saved password included, until you tap
  Connect. Changing a computer's address makes it first contact again.
- **Not Secure warning.** An unencrypted session shows a "Not Secure" banner for a few seconds, then
  an open lock on the control strip. Tap the lock to read what it means.
- **Secrets stay on the device.** The secrets file is not in cloud backups or device transfers. The
  Keystore keys cannot leave the device, so a copy would not be useful.

## Requirements

- Android 13 or later (`minSdk 33`; `targetSdk 37`).
- ABIs: `arm64-v8a` and `x86_64`.

## Build

You need:

- JDK 17 or later (the Kotlin toolchain is 17). The Gradle wrapper (Gradle 9.3.1) gets the rest:
  Android Gradle plugin 9.1.1, Kotlin 2.3.20 and the Compose BOM 2026.12.00 (Material 3 1.5.0).
- Android SDK with platform 37.
- NDK `28.2.13676358` and CMake `3.22.1` (install both with the SDK manager).

Clone with the LibVNCServer submodule:

```sh
git clone --recurse-submodules https://github.com/matinzd/marionette-android.git
# or, in a clone you already have:
git submodule update --init
```

Build, test and lint:

```sh
./gradlew assembleDebug              # app/build/outputs/apk/debug/
./gradlew testDebugUnitTest          # JVM unit tests (Robolectric for Room)
./gradlew lintDebug
./gradlew connectedDebugAndroidTest  # instrumented tests, needs a device or emulator
```

### Release signing

`./gradlew assembleRelease` reads `keystore.properties` at the repository root. This file is in
`.gitignore`; never commit it or the keystore. Example with placeholder values:

```properties
storeFile=/path/to/your-release.jks
storePassword=your-store-password
keyAlias=your-key-alias
keyPassword=your-key-password
```

Without this file the release APK is unsigned. The build never signs a release with the debug key.

## Project layout

| Path | What it holds |
|---|---|
| `app/src/main/kotlin/.../android/ard` | Apple Screen Sharing protocol: SRP login, record layer, messages, layouts. No Android imports. |
| `.../android/session` | Connection ladder, the Apple and VNC rungs, the shared connection interface. |
| `.../android/vnc` | Kotlin side of LibVNCClient, failures, reconnection policy, clipboard. |
| `.../android/input` | Keys and keysyms, modifier latch, pointer mapping, viewport and zoom, shortcuts. |
| `.../android/data` | Room database, DataStore preferences, Keystore secrets, address parser, thumbnails. |
| `.../android/discovery` | `_rfb._tcp` discovery with `NsdManager`. |
| `.../android/demo` | The demo computer. |
| `.../android/ui` | Compose screens: library, editor, session, settings, theme. |
| `app/src/main/cpp` | JNI bridge and CMake build for LibVNCClient ([README](app/src/main/cpp/README.md)). |
| `app/src/main/cpp/third_party/libvncserver` | LibVNCServer submodule, tag `LibVNCServer-0.9.15`. |
| `app/src/test`, `app/src/androidTest` | JVM unit tests and instrumented tests. |
| `app/schemas` | Exported Room schemas. |
| `docs/SPEC.md` | Product and technical spec, with pointers into the iOS source. |
| `docs/UX.md` | Session and app UX audit. |

(`.../android` is `app/src/main/kotlin/com/itsmatin/marionette/android`.)

## License

Marionette for Android is licensed under the GNU General Public License, version 3
([LICENSE](LICENSE)). It must be GPL because it links LibVNCClient.

- **Code ported from Marionette for iOS.** Most of the upstream packages are under the Apache
  License 2.0; its VNC package and the app are GPL-3.0-or-later. Each ported file has a header
  that names the upstream file and keeps its notice, for example:
  `Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.`
  The repository has no separate `NOTICE` file. The app shows the notices in Settings >
  Licences, from `app/src/main/res/raw/notice.txt`.
- **LibVNCServer / LibVNCClient** is GPL-2.0-or-later, used here under GPL-3.0. It is a git
  submodule and is compiled from source.
- Other parts: zlib (zlib License, from the NDK), AndroidX, Jetpack Compose and Kotlin libraries
  (Apache License 2.0). Some theme files keep the Android Open Source Project's Apache-2.0 header.

## Contributing

Issues and pull requests are welcome.

- Read [docs/SPEC.md](docs/SPEC.md) first. When you port code from the iOS app, add a header that
  names the upstream file and keeps its copyright and license.
- Run `./gradlew testDebugUnitTest lintDebug` before you open a pull request, and add tests for new
  logic.
- Do not weaken the connection ladder rules. A change that can send a password or open a session
  without encryption needs a clear reason and a test.
- Use [Conventional Commits](https://www.conventionalcommits.org/) for commit messages.
