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

Apple Screen Sharing logins (SRP, type 36) and its encrypted record layer do **not** go through
LibVNCClient. As in the iOS app (its `ARDCrypto` package does not use OpenSSL), they are written in
Kotlin on `javax.crypto` and `java.math.BigInteger` (see `docs/SPEC.md`, sections 5 and 7).
LibVNCClient is only the plain-VNC rung of the connection ladder.

What the built-in crypto cannot do (its MD5, AES and Diffie-Hellman functions fail on purpose):

- VeNCrypt and Anonymous TLS (TLS-wrapped VNC, offered by TigerVNC and others).
- Apple's Diffie-Hellman login (type 30) and UltraVNC MSLogon through LibVNCClient.

LibVNCClient picks the first security type the server offers that it can handle. Without TLS it
never picks VeNCrypt or Anonymous TLS. It does pick Apple DH (30) or MSLogon II whenever the client
has a `GetCredential` callback, and those logins then fail here. So the session code must not set
`GetCredential`, or must limit the client to None and VNC Authentication with
`SetClientAuthSchemes`.

To add them later, build OpenSSL 3 for the two ABIs (the iOS app builds it from a pinned
submodule) and switch `crypto_included.c`, `d3des.c`, `sha1.c` and `tls_none.c` to
`crypto_openssl.c` and `tls_openssl.c`. To add Tight, give LibVNCClient a `tjDecompress` that uses
the NDK's `AImageDecoder` (API 30+), as the iOS app does with Core Graphics.
