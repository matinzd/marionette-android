# Native code: LibVNCClient

`libmarionette_vnc.so` is LibVNCClient (the client half of
[LibVNCServer](https://github.com/LibVNC/libvncserver), GPL-2.0-or-later) plus a small JNI bridge
(`vnc_jni.c`) used by `com.itsmatin.marionette.android.vnc.VncClient`. It is built for `arm64-v8a`
and `x86_64`.

## Source

LibVNCServer is a **git submodule** at `third_party/libvncserver`, pinned to the tag
`LibVNCServer-0.9.15` (commit `9b54b1e`, the same commit the iOS app uses). A submodule keeps the
upstream history and licence clear and keeps this repository small. After cloning, run:

```sh
git submodule update --init
```

`CMakeLists.txt` lists the client sources itself and uses a hand-written `config/rfb/rfbconfig.h`.
Upstream's own CMake build is not used: it also builds the server and examples, its checks run test
programs (which fail when cross-compiling), and it writes files into the submodule. If the
submodule moves to another version, check `rfbconfig.h` again; the build stops until you do.

## Dependencies

| Need | Choice | Why |
|---|---|---|
| zlib (Zlib, ZRLE, cursor encodings) | The NDK's `libz.so` | Part of the platform, nothing to build. |
| Crypto | LibVNCClient's built-in functions (`crypto_included.c`, `d3des.c`, `sha1.c`) | Enough for security types None and VNC Authentication (DES). Nothing to build. |
| TLS | None (`tls_none.c`) | See below. |
| JPEG (Tight encoding) | None for now | Tight is off. Zlib and ZRLE still work. |

Apple Screen Sharing does **not** go through LibVNCClient: not the login (SRP, type 36), not the
encrypted record layer, and not the session after it. As in the iOS app (its `ARDCrypto` package
does not use OpenSSL), all of it is Kotlin on `javax.crypto` and `java.math.BigInteger`, in the
package `ard`. LibVNCClient is only the plain VNC rung of the connection ladder. Handing a
logged-in, decrypted stream to LibVNCClient would not work: a Mac then sends its own message types
(layouts, cursors, rekeys, status), and LibVNCClient ends the session at the first one it does not
know. See `docs/SPEC.md`, section 7.

What the built-in crypto cannot do (its MD5, AES and Diffie-Hellman functions fail on purpose):

- VeNCrypt and Anonymous TLS (TLS-wrapped VNC, offered by TigerVNC and others).
- Apple's Diffie-Hellman login (type 30) and UltraVNC MSLogon through LibVNCClient.

LibVNCClient picks the first security type the server offers that it can handle. Without TLS it
never picks VeNCrypt or Anonymous TLS. It does pick Apple DH (30) or MSLogon II whenever the client
has a `GetCredential` callback, and those logins then fail here. So `vnc_jni.c` does not set
`GetCredential`, and limits the client to None and VNC Authentication with `SetClientAuthSchemes`.

To add TLS later, build OpenSSL 3 for the two ABIs (the iOS app builds it from a pinned
submodule) and switch `crypto_included.c`, `d3des.c`, `sha1.c` and `tls_none.c` to
`crypto_openssl.c` and `tls_openssl.c`. To add Tight, give LibVNCClient a `tjDecompress` that uses
the NDK's `AImageDecoder` (API 30+), as the iOS app does with Core Graphics.

## The JNI bridge (`vnc_jni.c`)

Kept small on purpose; everything that can be decided in Kotlin is (`vnc/VncConnection.kt`).

- **Socket.** Kotlin opens the TCP connection and passes a duplicate descriptor. LibVNCClient is
  told it is already connected (`listenSpecified`) and closes it on cleanup. Kotlin cancels a
  handshake by shutting its socket down.
- **One thread.** Connect, the wait-and-handle loop and every send run on the session thread, in
  JNI calls from it. Callbacks use the `JNIEnv` of the current call; no thread is attached.
- **Callbacks.** `onResize`, `onFrame`, `onClipboard` and `onCursor` on `VncClient`, looked up
  once with `GetMethodID`. A failed lookup fails every plain VNC connection, so the R8 rules in
  `app/proguard-rules.pro` keep every private `on*` method of `VncClient`.
- **Pixels.** LibVNCClient's default 32-bit format is R, G, B, X in memory, the layout of an
  `RGBA_8888` Bitmap. At the end of each update the changed area is copied into the Bitmap with
  alpha forced to 255 (`jnigraphics`). Kotlin hears of the update only when a pixel changed, so
  the answer to a probe does not make it copy the whole screen.
- **Probe.** `nativeRequestPixel` asks for one pixel, not incrementally, so the server must answer
  even when nothing changed. Kotlin (`vnc/IdleProbe.kt`) sends it after 1 s of quiet, to see that
  the link is alive and to time a round trip.
- **Errors.** Why a handshake failed is only in LibVNCClient's log lines; their format strings are
  matched, as the iOS shim does, and kept per thread.
- **Text.** Clipboard text, the desktop name and reasons cross as `byte[]` (Kotlin decodes them).
  The password arrives as `byte[]` and is wiped after use. Nothing secret is logged.
- **Clipboard.** Classic cut text only. Setting `GotXCutTextUTF8` would announce the extended
  clipboard, of which LibVNCClient handles only Provide, so servers that send Notify would never
  deliver. The extended clipboard (UTF-8, as the iOS shim does it) is a later step.
- **Encodings.** `copyrect zrle zlib hextile raw`. The pointer's shape comes apart from the
  picture (`useRemoteCursor`, RichCursor and XCursor): `GotCursorShape` hands it to `onCursor` as
  Android colours, clear where the mask is not set.
