# Marionette for Android: product and technical spec

Status: draft. Reference app: [TuringSoftware/Marionette](https://github.com/TuringSoftware/Marionette)
(iOS, version 1.0.1, build 3). Paths below are relative to the root of that repository. The protocol
reference is `Docs/protocol/apple-screen-sharing.md`; this spec does not copy it, it points to it.

## 1. Summary of the original app

Marionette is a remote desktop viewer for iPhone and iPad (iOS/iPadOS 26+, SwiftUI, Swift 6). It is
built first for the Screen Sharing server that every Mac has. It speaks Apple's own extension of
VNC (RFB `003.889`): account login with SRP, an encrypted record layer, "Standard" mode (encrypted
framebuffer updates over TCP) and "High Performance" mode (HEVC 4:4:4 or H.264 video plus AAC-ELD
sound over SRTP/UDP, on virtual displays sized to the device). Any other VNC server works through
LibVNCClient. It can tunnel a session through SSH and move files over SFTP or over Apple's own file
transfer messages. It shares the clipboard, has touch and trackpad input with real Mac trackpad
gestures, an on-screen Mac keyboard, Bonjour discovery, reconnection, and passwords and SSH keys in
the Keychain. It collects no data and has no server of its own (`Docs/privacy-policy.md`).

## 2. Feature list (with source pointers)

| # | Feature | Where in the reference repo |
|---|---|---|
| F1 | Library of saved computers (grid of cards with last-frame thumbnail, "Connected 5 min ago" / "Never connected", "On this network" mark). Connect, Edit, Duplicate, Delete. | `App/Marionette/Library/LibraryView.swift`, `App/Marionette/Library/ComputerCard.swift`, `Packages/MarionetteKit/Sources/MarionetteKit/LibraryModel.swift` |
| F2 | Bonjour discovery of `_rfb._tcp` services; unsaved ones show in an "On This Network" section with Connect and Add. Handles "Local Network Access Is Off". | `Packages/MarionetteKit/Sources/MarionetteKit/BonjourDiscovery.swift`, `App/Marionette/Library/LibraryView.swift` |
| F3 | Computer editor: Address (parses `user@host:port`, `vnc://`, `[v6]:port`), Name, User Name, Password, Password Security, Connection (Mode, Port, View Only, SSH tunnel), Display (Computer's Displays / Fit This Device, Retina, Secondary Display, Quality), Play Sound, Share Clipboard. Address `demo` opens the built-in demo. | `App/Marionette/Editor/ComputerEditorView.swift`, `Packages/MarionetteKit/Sources/MarionetteKit/ComputerEditorModel.swift`, `Packages/MarionetteKit/Sources/MarionetteKit/ComputerConfiguration.swift` |
| F4 | Connection ladder: High Performance, then Standard, then plain VNC; strict rules so a fallback never weakens security. | `Packages/MarionetteKit/Sources/MarionetteKit/ConnectionLadder.swift`, `Docs/architecture.md` |
| F5 | Apple Screen Sharing back end: logins (SRP type 36, DH type 30, VNC password type 2), record layer, session select, Standard mode (zlib Full, `0x3f3` Adaptive), layouts, cursor shapes, heartbeat. | `Packages/AppleScreenSharing/Sources/ARDCrypto/*`, `Packages/AppleScreenSharing/Sources/ARDProtocol/*`, `Packages/AppleScreenSharing/Sources/AppleScreenSharing/*` |
| F6 | High Performance mode: virtual displays (`0x1d`), media offer (`0x1c`), SRTP video and sound, RTCP/rate reports, loss recovery, HDR, up to two displays. | `Packages/AppleScreenSharing/Sources/ARDProtocol/MediaNegotiation.swift`, `Packages/AppleScreenSharing/Sources/ARDProtocol/RTP.swift`, `Packages/AppleScreenSharing/Sources/ARDProtocol/VideoDepacketizer.swift`, `Packages/AppleScreenSharing/Sources/ARDProtocol/ReorderBuffer.swift`, `Packages/AppleScreenSharing/Sources/ARDProtocol/ReceiveBandwidthEstimator.swift`, `Packages/AppleScreenSharing/Sources/AppleScreenSharing/MediaStream.swift`, `Packages/SwiftSRTP`, `Packages/RemoteDesktopDecode/Sources/RemoteDesktopDecode/*` |
| F7 | Plain VNC back end (any server), Full or Adaptive quality (client lowers JPEG quality, then colour depth). | `Packages/SwiftVNCClient/Sources/SwiftVNCClient/VNCClient.swift`, `Packages/SwiftVNCClient/Sources/SwiftVNCClient/VNCQuality.swift`, `Packages/SwiftVNCClient/Sources/VNCBackend/VNCBackend.swift` |
| F8 | SSH tunnel (password, keyboard-interactive, public key; host key check, known hosts). | `Packages/RemoteDesktopTransport/Sources/RemoteDesktopTransport/SSHConnection.swift`, `Packages/MarionetteKit/Sources/MarionetteKit/SSHAccess.swift`, `Packages/MarionetteKit/Sources/MarionetteKit/KnownHosts.swift`, `App/Marionette/SSHKeys/KnownHostsView.swift` |
| F9 | SSH key manager: new key (Ed25519; ECDSA 256/384/521; RSA 1024–4096, default 3072), import, Secure Enclave P-256 key, copy public key, passphrase. | `Packages/MarionetteKit/Sources/MarionetteKit/SSHKeys.swift`, `Packages/MarionetteKit/Sources/MarionetteKit/SSHKeyFormModel.swift`, `Packages/MarionetteKit/Sources/MarionetteKit/HardwareKeys.swift`, `App/Marionette/SSHKeys/SSHKeysView.swift` |
| F10 | Files sheet: send files (Apple file transfer `0x22`, to `~/Downloads`), browse/upload/download over SFTP ("Sign In over SSH"), transfer list with progress and cancel. Received files go to the app's Documents folder. | `App/Marionette/Session/FilesSheet.swift`, `Packages/MarionetteKit/Sources/MarionetteKit/FileAccess.swift`, `Packages/MarionetteKit/Sources/MarionetteKit/TransferQueue.swift`, `Packages/RemoteDesktopTransport/Sources/RemoteDesktopTransport/SFTPFileTransfer.swift`, `Packages/AppleScreenSharing/Sources/AppleScreenSharing/ARDFileTransfers.swift` |
| F11 | Drag files into and out of the Mac. | `App/Marionette/Session/FileDropHandler.swift`, `App/Marionette/Session/RemoteDragWell.swift`, `Packages/MarionetteKit/Sources/MarionetteKit/FileDrags.swift`, `Packages/AppleScreenSharing/Sources/AppleScreenSharing/ARDFileDrags.swift` |
| F12 | Clipboard sharing: modes "When You Paste" (default), Automatic, Off. Paste control: From Clipboard, Password…, Login Password. | `Packages/MarionetteKit/Sources/MarionetteKit/ClipboardBridge.swift`, `Packages/MarionetteKit/Sources/MarionetteKit/ClipboardConversion.swift`, `Packages/AppleScreenSharing/Sources/ARDProtocol/PasteboardArchive.swift`, `App/Marionette/Session/PasteControl.swift`, `App/Marionette/Session/PasswordEntryBar.swift` |
| F13 | Input: Touch mode (finger is the pointer) and Trackpad mode (relative cursor); tap, long-press for right click/drag, two-finger scroll with momentum, pinch/rotate/smart zoom/swipe forwarded as Mac gestures; macOS 27.3+ real touches (`0x26`); hardware keyboard, mouse, Pencil. | `Packages/RemoteDesktopInteraction/Sources/RemoteDesktopInteraction/GestureEngine.swift`, `Packages/RemoteDesktopInteraction/Sources/RemoteDesktopInteraction/PointerInterpreter.swift`, `Packages/RemoteDesktopInteraction/Sources/RemoteDesktopInteraction/DirectTouchInterpreter.swift`, `Packages/RemoteDesktopInteraction/Sources/RemoteDesktopInteraction/ViewportModel.swift`, `App/Marionette/Session/InputCaptureView.swift`, `Packages/AppleScreenSharing/Sources/ARDProtocol/DigitizerReport.swift` |
| F14 | Keyboard: system keyboard with a bar of Mac keys (latching modifiers: tap = next key, tap again = lock, third tap = off; Esc, Tab, arrows, function keys); a full Mac keyboard drawn by the app with a trackpad beside it. | `App/Marionette/Session/KeyboardAccessory.swift`, `App/Marionette/Session/KeyCaps.swift`, `App/Marionette/Session/MacKeyboardView.swift`, `App/Marionette/Session/InputDeck.swift`, `Packages/RemoteDesktopInteraction/Sources/RemoteDesktopInteraction/KeyTranslator.swift`, `Packages/RemoteDesktopInteraction/Sources/RemoteDesktopInteraction/ModifierLatch.swift`, `Packages/RemoteDesktopInteraction/Sources/RemoteDesktopInteraction/MacKeyboardLayout.swift`, `Packages/MarionetteKit/Sources/MarionetteKit/DeckLayout.swift` |
| F15 | Shortcut menu (Spotlight, App Switcher, Mission Control, Force Quit, Lock Screen, Copy/Paste/Undo, screenshots, ...). | `Packages/RemoteDesktopInteraction/Sources/RemoteDesktopInteraction/ShortcutCatalog.swift`, `App/Marionette/Session/ControlStrip.swift` |
| F16 | Displays: Fit This Device (virtual display sized to the pane, debounced), Scale to Fit / Actual Size zoom, pick a Mac display, second display in its own window (iPad), external monitor (mirrored / external only / both). | `Packages/RemoteDesktopInteraction/Sources/RemoteDesktopInteraction/VirtualDisplaySizer.swift`, `Packages/RemoteDesktopInteraction/Sources/RemoteDesktopInteraction/ViewportModel.swift`, `App/Marionette/Session/ExternalDisplayController.swift`, `Packages/MarionetteKit/Sources/MarionetteKit/ExternalDisplay.swift`, `App/Marionette/Session/ControlStrip.swift` |
| F17 | Curtain mode (Mac's screen shows a padlock; Standard mode with Remote Management only). | `Packages/AppleScreenSharing/Sources/ARDProtocol/Curtain.swift`, `App/Marionette/Session/ControlStrip.swift` |
| F18 | Prompts: sign in (with "Remember Password"), verify server / changed host key, choose how to connect (ask console user / log in as yourself), key passphrase, keyboard-interactive. | `App/Marionette/Session/PromptSheets.swift`, `Packages/MarionetteKit/Sources/MarionetteKit/PromptBroker.swift`, `Packages/RemoteDesktopCore/Sources/RemoteDesktopCore/Prompts.swift` |
| F19 | Errors with recovery actions (Retry, Edit Credentials, Edit Connection, Open Settings, Connect with Standard Mode, Connect without Tunnel, Connect without Verifying, Help). | `Packages/RemoteDesktopCore/Sources/RemoteDesktopCore/Errors.swift`, `Packages/MarionetteKit/Sources/MarionetteKit/Presentation.swift`, `App/Marionette/Session/ConnectingViews.swift` |
| F20 | Resilience: automatic reconnect (4 tries, 1 s doubling to 8 s, 50 % jitter), High Performance to Standard on bad network, background grace period then clean end and reconnect on return. | `Packages/MarionetteKit/Sources/MarionetteKit/SessionSupport.swift` (`ReconnectionPolicy`), `Packages/MarionetteKit/Sources/MarionetteKit/SessionModel.swift`, `App/Marionette/MarionetteApp.swift` |
| F21 | Secrets: passwords per computer address, SSH keys app-wide; options "Require Face ID" (or Touch ID / Optic ID / Passcode, by device), "Include in Encrypted Backups", "Include in iCloud Keychain" (keys only). Marks for "proved identity" and "was encrypted" per address. | `Packages/MarionetteKit/Sources/MarionetteKit/SecretProtection.swift`, `Packages/MarionetteKit/Sources/MarionetteKit/KeychainSecretStore.swift`, `Packages/MarionetteKit/Sources/MarionetteKit/Platform.swift` |
| F22 | Settings: Default Input, Natural Scrolling, Trackpad Speed (0.5–2), Secondary Display Position, Clipboard Sharing, Version, Licences. | `App/Marionette/Settings/SettingsView.swift`, `Packages/MarionetteKit/Sources/MarionetteKit/SessionUIState.swift` (`SessionPreferences`) |
| F23 | Help sheets ("How to Turn On Screen Sharing", "...Remote Login", local network, High Performance needs, dragging files). | `App/Marionette/Library/HelpSheet.swift`, `Packages/MarionetteKit/Sources/MarionetteKit/Presentation.swift` (`HelpTopic`) |
| F24 | Demo computer on a simulated back end (also used by UI tests and screenshots). | `Packages/RemoteDesktopCore/Sources/RemoteDesktopSimulated/*`, `Packages/MarionetteKit/Sources/MarionetteKit/Scenarios.swift`, `Packages/MarionetteKit/Sources/MarionetteKit/ComputerConfiguration.swift` (`.demo`) |
| F25 | Support: review prompt after 5 sessions or days of use, one-time donation (`llc.turing.Marionette.one_time_donation`) after 10 (counted again after "later"), confetti. | `Packages/MarionetteKit/Sources/MarionetteKit/SupportPrompts.swift`, `App/Marionette/Platform/Donations.swift`, `App/Marionette/Library/SupportSheet.swift`, `App/Marionette/Shared/ConfettiView.swift` |
| F26 | iPhone Duo (foldable) layouts: laptop pose puts the input deck below the fold. | `App/Marionette/Session/FoldContext.swift`, `App/Marionette/Session/SessionArrangement.swift` |
| F27 | Menu commands for a hardware keyboard: New Computer, Refresh, Settings, SSH Keys, and a Session menu (paste options, Scale to Fit, Actual Size, ...). | `App/Marionette/MarionetteCommands.swift` |

## 3. Screens and navigation

Original (`App/Marionette/MarionetteApp.swift`): a `library` window group and a `session` window
group. A session is shown full screen over the library. Several sessions can be open at once; opening
a computer that already has a session brings that session back (`Packages/MarionetteKit/Sources/MarionetteKit/SessionStore.swift`).

Android (single activity, Compose Navigation):

```
Library (start)
 ├─ Computer editor           (full-screen dialog or route; Add / Edit)
 │    └─ SSH keys             (v2)
 ├─ Settings
 │    └─ Licences
 ├─ SSH keys → Key editor, Known hosts   (v2)
 ├─ Help (bottom sheet, one per topic)
 └─ Session/{computerId}
      ├─ Connecting state (steps, "SSH Tunnel" mark, Cancel)
      ├─ Prompt dialogs: Sign in, Verify server, Choose how to connect, Passphrase
      ├─ Live display + control strip
      │    ├─ Input panel: hidden / system keyboard + key bar / Mac keyboard / trackpad
      │    ├─ Paste menu
      │    ├─ More menu: Quality, shortcuts, Files…, Mute, Disconnect, Display, Curtain
      │    └─ Files (bottom sheet, v2)
      └─ Failure card with recovery actions; reconnect banner
```

Library screen: top app bar "Computers" with Add, Help, Settings, SSH Keys (v2). Adaptive grid of
cards. Empty state: "No Computers" with "How to Turn On Screen Sharing". Long press on a card:
Connect, Edit, Duplicate, Delete (with confirm "Delete this computer?").

Editor: sections as in F3. Cancel with unsaved changes asks "Discard your changes?". Port field
default 5900, SSH port default 22. Name placeholder is the address.

Session screen: the remote display fills the screen; the control strip floats at the bottom and can
collapse to a handle that fades after 4 s. Full-screen toggle hides system bars (Android immersive
mode). v1 keeps one open session at a time (see Open questions).
*Android: the strip docks in its own space beside the picture rather than over it: by default a
column at the side when the picture is letterboxed at the sides (a phone held sideways), else a row
at the bottom. It can be dragged by its grip to any edge, or placed from More > Controls Position;
the edge is kept as `session.controlsEdge` (`auto`, `bottom`, `top`, `left`, `right`). With the
system keyboard up it is a row over the keyboard. Folded, it is a handle that fades after 4 s, but
not while TalkBack is on. Full screen is on by default (see docs/UX.md).*

## 4. Data models and persistence

### 4.1 Original

- `ComputerConfiguration` (`Packages/MarionetteKit/Sources/MarionetteKit/ComputerConfiguration.swift`), stored as one JSON blob in a
  SwiftData `SavedComputer` row with columns `id` (unique UUID), `name`, `createdAt`,
  `lastConnected`, `lastModeRaw`, `configurationData`, `thumbnail` (external storage)
  (`Packages/MarionetteKit/Sources/MarionetteKit/ComputerRepository.swift`). The library sorts by `createdAt` then `name`.
- Fields: `id`, `name` (empty = show host), `host`, `port?` (nil = 5900), `backendID`
  (`appleScreenSharing` / `vnc` / `simulated`; it records what the computer was last found to speak),
  `username`, `mode` (automatic / highPerformance / standard), `quality` (adaptive / full), `display`
  (remoteDisplays / fitToDevice, default fitToDevice), `tunnel {isEnabled, host, port=22, username,
  keyName?}`, `audioEnabled=true`, `clipboardEnabled=true`, `observeOnly=false`, `isDemo`, and
  optional later fields `retina` (default true), `secondDisplay` (default false), `passwordStorage`.
- Derived rules: High Performance is allowed only with no tunnel and not a known VNC server; audio and
  Fit This Device only in High Performance.
- Session preferences in `UserDefaults` (`Packages/MarionetteKit/Sources/MarionetteKit/SessionUIState.swift`): keys `session.inputMode`,
  `session.inputPanel`, `input.defaultPanel`, `session.dockedInputPanel`, `session.fullScreen`,
  `session.controlsCollapsed`, `input.naturalScrolling`, `input.pointerSpeed`, `clipboard.mode`,
  `session.accessoryPage`, `session.zoomMode`, `session.audioMuted`, `session.hdr`,
  `input.secondaryDisplayEdge`. Support counters use `support.*` keys.
- Secrets in the Keychain, service `llc.turing.Marionette`, filed by kind and by address
  (host, port, route), so a password never goes to a changed address (`Packages/MarionetteKit/Sources/MarionetteKit/Platform.swift`,
  `Packages/MarionetteKit/Sources/MarionetteKit/KeychainSecretStore.swift`). Kinds: remote-desktop password, SSH password, SSH key, key passphrase,
  key metadata, "proven identity" mark, "was encrypted" mark.
- Known hosts: `Application Support/Marionette/known_hosts.json`, entries `{host, port, key, added}`,
  keyed by lower-case `host|port` (`Packages/MarionetteKit/Sources/MarionetteKit/KnownHosts.swift`).
- Received files: app Documents folder (visible in the Files app).

### 4.2 Android

- **Computers:** Room, one table `computer` with `id TEXT PRIMARY KEY`, `name`, `createdAt`,
  `lastConnected`, `lastMode`, `configJson TEXT`. Keep the same idea: settings in one JSON column
  (kotlinx.serialization, `ignoreUnknownKeys = true`, defaults on every field) so new options need no
  migration. Thumbnails as JPEG files in `filesDir/thumbnails/<id>.jpg`, not in the database.
- **Preferences:** Jetpack DataStore (Preferences), same key names as above.
  *`session.zoomMode` also takes `fill` (cover the screen, crop the longer side), which iOS does
  not have; iOS reads it as `fit`. Android also keeps `session.controlsEdge` (section 3) and
  `hints.gestures` (the first session's gesture hints were put away).*
- **Secrets:** one AES-256-GCM key in Android Keystore (StrongBox when present). Secrets are encrypted
  with it and stored in a DataStore file `secrets.pb`, keyed the same way as the original
  (kind + computer id + host:port + route). For "Require biometrics", use a second Keystore key with
  `setUserAuthenticationRequired(true)` and unlock it once per session with `BiometricPrompt`, as the
  original asks once per session (`SecretAccess`). Do not use `EncryptedSharedPreferences` (the
  security-crypto library is deprecated).
- **Backups:** exclude the secrets file and the Keystore-wrapped data by default through
  `dataExtractionRules` (Keystore keys are not backed up, so a restored blob is useless anyway). The
  "Include in Encrypted Backups" option therefore does not map; see section 6.
- **Known hosts (v2):** JSON file `filesDir/known_hosts.json`, same shape.
- **Received files:** `MediaStore.Downloads` under `Download/Marionette/`.

## 5. Network and protocol details

The full, tested description is `Docs/protocol/apple-screen-sharing.md`. The byte layouts that doc
does not give in full (layout `0x451`, `SetDisplayConfiguration 0x1d`, the port message, media offer
`0x1c`, ViewerInfo `0x21`, the pasteboard archive) must be taken from the Swift sources in
`Packages/AppleScreenSharing/Sources/ARDProtocol/` (`Packages/AppleScreenSharing/Sources/ARDProtocol/DisplayLayout.swift`, `Packages/AppleScreenSharing/Sources/ARDProtocol/MediaNegotiation.swift`,
`Packages/AppleScreenSharing/Sources/ARDProtocol/ClientMessages.swift`, `Packages/AppleScreenSharing/Sources/ARDProtocol/ServerMessages.swift`, `Packages/AppleScreenSharing/Sources/ARDProtocol/PasteboardArchive.swift`, `Packages/AppleScreenSharing/Sources/ARDProtocol/Handshake.swift`). Port
the unit-test fixtures in `Packages/AppleScreenSharing/Tests` with them.

Key facts for the port:

- **Ports:** TCP 5900 (default, editable). High Performance media on UDP 5900 (sound), 5901 and 5902
  (pictures), same numbers bound locally, to the same address the TCP connection reached. SSH 22.
- **Discovery:** DNS-SD `_rfb._tcp`. Online state is matched by lower-case host name.
- **Handshake:** server sends `RFB 003.889\n`; echo it for Apple's extensions, answer `003.008` for
  plain RFB. A version line that is not `003.889` is not a Mac: go to the VNC rung, before asking
  for a password (on first contact, only after the person agrees; see section 8, item 5).
- **Security types from a Mac:** 30 (DH), 33 (RSA), 36 (SRP), 35 (Kerberos), plus 2 if "VNC viewers
  may control the screen with password" is on. Use SRP (36). Never fall back to 30 after a failed SRP.
  Send the type byte and SRP message 1 in **one write** (else macOS 15.6 can loop and need a daemon
  restart).
- **SRP:** RFC 5054 4096-bit group, g = 5, SHA-512; U and I are both the account name;
  `x = H(salt ‖ H(":" ‖ PBKDF2-HMAC-SHA512(password, salt, iterations, 128)))`; option string
  `mda=SHA-512,replay_detection,kdf=SALTED-SHA512-PBKDF2`. About 156,250 PBKDF2 rounds; it must take under ~1 s. It runs
  with the login's socket work on `Dispatchers.IO`, stops when the attempt is cancelled (the
  thread is interrupted), and more than 2,000,000 rounds are refused. The **login key** after SRP is the first 16 bytes
  of `SHA-256(K)`. It unwraps the rekey and seals the
  session-select command 2 credentials.
- **ClientInit:** `0xc1` (shared, session select, extended).
- **Session select:** clear-text offer after ServerInit when the account is not the console user.
  Answer command 0 (ask the console user) or command 2 (log in as yourself, with an AES-128-ECB
  credential block under the login key). Status 1 = declined, the viewer may answer again.
- **Prelude:** ViewerInfo, SetMode (control), AutoPasteboard (start), `SetEncryption 1`,
  `SetEncryption 2`. The rekey arrives as an update rectangle with encoding `0x44f` (36 bytes,
  AES-ECB under the login key).
- **Record layer:** AES-128-CBC per direction, record = `u16 length ‖ AES-CBC(u16 body length ‖ body
  ‖ filler ‖ SHA-1(sequence ‖ plaintext))`, max 65,520 bytes.
- **Input:** `0x10` EncryptedInputEvent (one AES-128-ECB block under the record-layer key). Use flags
  `00` and no key code; keysyms are X11 (Command = `Super_L`, Option = `Meta_L`). Apple swaps pointer
  button bits 1 and 2 versus RFB. Fill the pointer block's "microseconds since the previous event"
  field: with flags `00` the Mac uses it to detect double clicks. A character above U+FFFF goes as its
  two UTF-16 surrogates, each as a keysym `0x01000000 + code unit` (for example 👍 is `0x0100D83D`,
  `0x0100DC4D`). Held keys do not repeat: send repeats from the client (225 ms, then
  every 30 ms). Hold all input until 2.6 s after the handshake, and from a display change until 1 s
  after the new layout.
- **Updates:** arm with `AutoFrameBufferUpdate 0x09` over the whole framebuffer at interval 0; re-arm
  after every layout. Full quality = zlib (encoding 6); Adaptive = `0x3f3` then zlib. Cursor shapes
  `0x450` (zlib BGRX + alpha plane, cached by id); to get a fresh shape, move the pointer one point
  aside and back.
- **Scrolling and gestures:** message `0x17`, kind 11 scroll wheel (58 bytes, phases needed for
  swipe navigation), kinds 1–8 gestures. Layouts in the protocol doc, section "Trackpad gestures".
- **Clipboard:** `MiscStatus 2` announces a Mac change; archives are zlib streams that are
  sync-flushed and **not finished** (a finished stream is silently ignored). Files are never carried
  by the clipboard.
- **Liveness:** `MiscStatus 4` heartbeat every 2.1 s; treat 15 s of silence as lost. Allow a long
  connect timeout (about 20 s) because a sleeping Mac takes 9–11 s to accept TCP after network wake.
- **File transfer `0x22`:** commands 1 fetch, 2 destination, 5 stop, 100 summary, 101 item, 102 data
  (≤ 64 KiB pieces), 103 compressed, 104 end (status little-endian), 200 received, 300 progress. Names
  use Finder spelling (`:` and `/` swapped). Cancel an upload by sending end; a download by command 5.
- **High Performance (v2):** SRTP `AES_CM_256_HMAC_SHA1_80`; video payload type 100 (HEVC RExt 4:4:4,
  8 or 10-bit) or 123 (H.264); sound payload type 101, AAC-ELD without SBR, 480 samples per frame.
  The Mac resends nothing; one keyframe request per second; RTCP receiver reports must carry a real
  report block; `RCTL` bandwidth is a ceiling. Never ask for more than 3840 × 2160 pixels.
- **Plain VNC:** RFB 3.8 with security None and VNC Authentication (DES) at minimum. On a Mac in plain RFB, `SetPixelFormat` takes only 16 or 32 bpp.
- **Tunnel:** SSH `direct-tcpip` channel to `localhost:5900` when the SSH server is the computer
  itself, else to the computer's host. Tunnelled sessions are Standard only, without sound.

## 6. Platform features with no direct Android equivalent

| Original (iOS) | Android substitute |
|---|---|
| Bonjour, `NSBonjourServices`, local network permission prompt | `NsdManager` discovery + `WifiManager.MulticastLock` while browsing. Newer Android versions add a local network permission for apps that target them: check the rule for our target SDK and handle denial with the same "Local Network Access Is Off" state. |
| Keychain items with Face ID / Touch ID | Keystore key with user authentication + `BiometricPrompt` (BIOMETRIC_STRONG or DEVICE_CREDENTIAL). |
| Secure Enclave SSH key (P-256, signs via callback) | Keystore EC P-256 key in StrongBox (TEE if no StrongBox), signing with `Signature("SHA256withECDSA")`, exposed to the SSH library as `ecdsa-sha2-nistp256`. v2. |
| iCloud Keychain sync | Out of scope: no equivalent for app secrets. |
| "Include in Encrypted Backups" | Out of scope for v1: secrets stay on the device. Keystore keys cannot be backed up. |
| SwiftData / UserDefaults | Room / DataStore. |
| Metal renderer, EDR HDR (PQ to EDR layer) | v1: `Bitmap` framebuffer drawn in Compose `Canvas` (or a `SurfaceView` if profiling says so). HDR out of scope until v2+ (needs `SurfaceView` + HDR `MediaCodec` output). |
| VideoToolbox HEVC 4:4:4 hardware decode | `MediaCodec`. Few Android hardware decoders do HEVC Range Extensions 4:4:4. Probe like `Packages/RemoteDesktopDecode/Sources/RemoteDesktopDecode/DecoderCapabilities.swift` (decode one small keyframe); otherwise offer H.264 (pt 123). v2. |
| AudioToolbox AAC-ELD | `MediaCodec` `audio/mp4a-latm` with AAC-ELD profile + `AudioTrack`. v2. |
| libsrtp | Kotlin AES-CTR + HMAC-SHA1 (javax.crypto) or libsrtp via NDK. v2. |
| `UIPasteboard`, "Allow Paste?" alert, concealed items | `ClipboardManager`. Android reads the clipboard only while the app has focus. "When You Paste" maps directly. "Automatic" uses `OnPrimaryClipChangedListener` while focused; skip clips with `ClipDescription.EXTRA_IS_SENSITIVE`. |
| Background grace period (~30 s via `beginBackgroundTask`) | On `ON_STOP`, keep the connection for ~25 s, then end it cleanly; reconnect on `ON_START`. No foreground service in v1. |
| Multiple scenes (second display in its own window), external monitor | v2: `Presentation` API / `DisplayManager` for an external display. Second-window: out of scope. |
| iPhone Duo fold postures | Jetpack WindowManager `FoldingFeature` (half-opened, horizontal = laptop pose: deck below the fold). v2. |
| Hardware keyboard, mouse, trackpad, Apple Pencil, `UIKeyCommand` menus | `onKeyEvent` / `onPreviewKeyEvent` for keyboards (v1); mouse/stylus via pointer events and `requestPointerCapture` (v2); keyboard shortcuts menu (v2). |
| Files app document picker, `UIFileSharingEnabled` | Storage Access Framework (`OpenMultipleDocuments`), downloads to MediaStore. |
| Drag and drop from other apps | Compose `dragAndDropTarget` in multi-window. v2. |
| StoreKit donation, App Store review prompt | Play Billing / Play In-App Review. Out of scope for v1 (see Open questions). |
| TipKit tips | Out of scope. |
| Haptics | `HapticFeedback` / `View.performHapticFeedback`. |
| SF Symbols | Material Symbols. |

### Android permissions

- `INTERNET`, `ACCESS_NETWORK_STATE`: connections.
- `CHANGE_WIFI_MULTICAST_STATE`: hold a multicast lock while browsing for `_rfb._tcp`.
- `USE_BIOMETRIC`: unlock protected secrets.
- `ACCESS_LOCAL_NETWORK` (runtime, `NEARBY_DEVICES` group): with `targetSdk 37`, Android 17
  blocks all local network traffic without it, TCP to a saved computer included, and mDNS. Asked
  for when the library opens and when a session starts. Not asked on Android 16 and earlier,
  where `INTERNET` grants it (Open question 9).
- No storage permission: files go through the Storage Access Framework and MediaStore.
- v2 only, if chosen: `FOREGROUND_SERVICE` and a service type for long background sessions.

## 7. Proposed Android architecture

- Kotlin 2.x, Jetpack Compose, Material 3, single activity, Navigation 3 (`androidx.navigation3`,
  the Compose navigation library that the `android create` template uses).
- `minSdk 33` (Android 13; decided, see Open question 11), `targetSdk` latest.
- Application id and namespace: `com.itsmatin.marionette.android`.
- Plain VNC (F7) uses LibVNCClient, built from source with the NDK and called over JNI
  (`app/src/main/cpp`). The app is therefore GPL-3.0 (see Open question 1).
- One Gradle module `app`, and one pure-Kotlin JVM module `protocol` (RFB/ARD messages, crypto,
  decoders, no Android imports) so protocol code runs in fast JVM unit tests with the reference
  fixtures. Nothing more until it is needed.
  *Status: the module split is deferred. Apple's protocol lives in `app`, package `ard`, with no
  Android imports, so its tests already run on the JVM without Robolectric. Moving it to a
  `protocol` module later is a file move.*
- **The Apple rung and LibVNCClient (decided).** The Apple rung is written entirely in Kotlin
  (`ard` for the protocol, `session/AppleConnection.kt` for the socket, threads and Bitmap):
  version line, SRP login (type 36), session select, prelude, record layer, Standard mode,
  layouts, cursors and input. LibVNCClient is only the plain VNC rung. A split where Kotlin does
  the login and then hands a decrypted socket pair to LibVNCClient does not work: after the login
  the stream carries Apple's own messages (layouts `0x451`, cursors `0x450`, rekey `0x44f`, status
  `0x14`, pasteboard `0x1f`), and LibVNCClient stops at the first message type it does not know.
  The iOS app makes the same split (`AppleScreenSharing` does not use LibVNCClient). The two rungs
  meet in `session/RemoteConnection.kt`: one interface for the screen, and `ConnectionLadder`
  (ported from `ConnectionLadder.swift`) decides which rung runs and when it may step down.
- State: one ViewModel per screen (`LibraryViewModel`, `EditorViewModel`, `SessionViewModel`,
  `SettingsViewModel`), each exposing a single `StateFlow<UiState>`. One-shot events (prompts) as a
  `StateFlow<Prompt?>` the screen answers.
- The session lives in `SessionViewModel` (scoped to the session route), using `viewModelScope` and
  `Dispatchers.IO` for sockets. One `ServerConnection` class per protocol (Apple, plain VNC), with a
  small shared interface only because there are two of them: `connect`, `events: Flow`, `send(input)`,
  `close`. No back-end registry, no plug-in system.
- Manual dependency wiring in an `App` class (no DI framework).
- Libraries:
  - `androidx.room`, `androidx.datastore:datastore-preferences`
  - `kotlinx.serialization-json`, `kotlinx.coroutines`
  - `androidx.biometric`
  - `androidx.window` (v2, folds)
  - SSH (v2): sshj or Apache MINA SSHD (Apache-2.0); both have SFTP and `direct-tcpip`.
  - Crypto: platform `javax.crypto` / `java.math.BigInteger` cover SRP, PBKDF2-HMAC-SHA512, AES-ECB/CBC,
    SHA-1/256/512, MD5, DH. DES for VNC auth needs bit-reversed key bytes (also in JCA).
  - zlib: `java.util.zip.Inflater` (keep one inflater per stream; Apple's streams are never finished).
- Theme: Material 3 with dynamic colour off by default. Until Open question 2 is answered, the app
  uses its own colours and icon. If the original accent is allowed: seed from the original accent colour
  (light: Display P3 0.752, 0.178, 0.228, about `#C02D3A` in sRGB; dark: P3 1.0, 0.45, 0.37, about
  `#FF735E`; convert exactly when making the theme). App name and icon: see Open questions.
- English only (every string catalog in the original has English and no other language).

## 8. Scope

### MVP (v1), in priority order

1. Library: list saved computers, add / edit / duplicate / delete, Room persistence, thumbnails.
2. Editor: address parsing (`ParsedAddress`), name, user name, password, port, View Only, Mode
   (Automatic / Standard only; High Performance hidden), Quality (Full in v1), Share Clipboard.
3. Apple Screen Sharing, Standard mode: SRP login, session select (both commands), prelude and record
   layer, `0x10` input, zlib Full quality, layouts `0x451`, `SetDisplay` to pick a display, cursor
   shapes, heartbeat and 15 s timeout, input hold after login.
   *Status: done except Apple's pasteboard (`0x1f`/`0x20`): on a Mac session, Paste types the
   text. DH (type 30) and VNC password (type 2) on the Apple rung are not ported; a Mac without
   SRP falls to the plain VNC rung, which asks for its VNC password.*
4. Plain VNC for servers that are not Macs: RFB 3.8, security None and VNC password, Raw / CopyRect /
   ZRLE / Tight-or-zlib (pick the smallest set that covers TigerVNC and the Linux test VMs).
5. Connection ladder rules that keep security: non-Mac version line goes to VNC; SRP server-proof
   failure stops; a saved password never goes to the VNC rung, except on first contact when the
   version line says the server is not a Mac (then VNC is its own protocol); "proved identity" and "was encrypted" marks block plainer rungs; "Not Secure" warning
   on unencrypted sessions: a banner for 4 s after connect (10 s with TalkBack), then an open-lock
   icon on the control strip that explains the risk when tapped, and an error dot on the folded
   handle.
   *Where Android is stricter than iOS (from the review of phase 3). The goal: something on the
   network cannot remove the encryption, or get a saved password, unless the person sees a clear
   warning and agrees. The version line, the security types and ServerInit's `SetEncryption` bit
   all travel in clear, so none of them alone may decide that a session goes without encryption.*
   - *A Mac is told by its SRP group too. iOS takes "a Mac" from types 30 and 33 in the offer; a
     machine in the middle can strip them, and the `SetEncryption` bit, and get a session in
     clear with a real Mac on first contact. The 4096-bit group is bound into the SRP proofs
     (M1 starts with H(N) xor H(g)), and only a Mac uses it, so after such a login the session
     must be encrypted or the rung stops with "not encrypted".*
   - *A first session in clear needs the person's consent. On first contact, before the plain
     VNC rung runs (the version line said "not a Mac", or a Mac offered no SRP), and before an
     Apple-protocol server that is not a Mac (wayshare) opens a session it will not encrypt, a
     "Connect Without Encryption?" dialog explains why. Nothing more is sent, the saved password
     included, until the person taps Connect; Cancel ends with "Connection Wouldn't Be
     Encrypted". iOS sends the saved password to plain VNC on first contact without asking, so a
     forged version line could collect a DES response to crack offline. After the first session
     the computer is no longer first contact: either the person agreed before, or the marks
     below rule the ladder. Changing a computer's address makes it first contact again.*
   - *"Connect Anyway" is not offered when the computer's sessions were encrypted before. Every
     Mac session is encrypted, so a Mac that proved its identity has both marks, and Connect
     Anyway (which lifts only the identity check) could only reach plain VNC and then stop with
     "not encrypted". Lifting the encryption mark too would quietly weaken security, so the
     failure instead says the computer will not be reached without encryption, and to delete it
     and add it again if it really changed. This matches the iOS comment on `requiresEncryption`
     ("no way around this but adding the computer again"); iOS still shows the button.*
6. Prompts: sign in with "Remember Password", choose how to connect, console user declined.
7. Input: Touch mode and Trackpad mode (tap, double tap, long press = right click / drag, two-finger
   scroll as `0x17` kind 11 with phases and momentum, pinch to zoom the local viewport), Scale to Fit
   / Actual Size, natural scrolling, trackpad speed.
   *Status: done except scroll phases and momentum: two-finger scrolling goes as wheel notches,
   which the Apple rung sends as `0x17` kind 11 without phases, so there is no momentum and no
   swipe navigation.*
8. Keyboard: system keyboard (via a hidden text field) plus a key bar with latching ⌘ ⌥ ⌃ ⇧, Esc, Tab,
   arrows; hardware keyboard; shortcut menu (F15).
9. Clipboard text both ways, modes When You Paste / Automatic / Off; paste the saved login password.
10. Secrets in Keystore, optional biometric unlock per computer.
11. Discovery of `_rfb._tcp` with "On This Network" section.
    *Status: done (`discovery/`). Services resolve to IP addresses (IPv4 first), not `.local`
    names, because NsdManager reports addresses. A saved computer is marked "On this network" when
    its address matches what was found. A found machine is added in one tap ("Add"), or added
    and connected by tapping its card.*
12. Errors with recovery actions and help sheets; automatic reconnect with the original policy;
    clean end after ~25 s in the background.
13. Settings screen (F22 minus Secondary Display Position) and Licences.
    *Status: done. "Default Input" picks Touch or Trackpad: the iOS input panels it chooses
    between (Mac keyboard, trackpad deck) are v2. "Automatically" sends copies only on encrypted
    sessions that carry a clipboard, as on iOS. In v1 that is none, so it acts as "When You
    Paste".*
14. Demo computer (simulated back end) for Play review and UI tests.
    *Status: done (`demo/`): the address `demo`, or "Try the Demo" in the empty library, opens a
    desktop that echoes the input it receives. It is much smaller than the iOS simulator.*

**Limit of v1:** Full quality only and no SSH tunnel means v1 is in practice for a local network.
The first Full-quality frame of a 2048 × 1536 screen was 5.8 MB compressed.

### v2

- High Performance: virtual displays (Fit This Device, Retina), media offer, SRTP, H.264 first, HEVC
  4:4:4 where the probe succeeds, RTCP and rate reports, keyframe recovery, constrained profile, fall
  back to Standard on a poor network.
- Sound (AAC-ELD) and Mute.
- Adaptive quality: `0x3f3` decoder for Apple; adaptive JPEG/colour for plain VNC.
- SSH tunnel, known hosts, SSH key manager (incl. StrongBox keys), keyboard-interactive.
- Files: Apple file transfer `0x22` (send to Downloads), SFTP browser, transfer list.
- File drag in and out of the Mac.
- Mac gestures forwarded (magnify, rotate, smart zoom, swipe, look up); macOS 27.3+ touches `0x26`.
- On-screen Mac keyboard with trackpad (input deck); foldable laptop pose.
- Two displays, external display, Secondary Display Position.
- Curtain mode.
- HDR.
- Mouse and stylus with pointer capture.
- Several sessions at once.
- Review prompt and donation (if wanted).

## 9. Open questions

1. **Licence.** *Resolved: LibVNCClient over NDK/JNI, so the app is GPL-3.0 (`LICENSE`).*
   The original is GPL-3.0-or-later as a whole only because it links LibVNCClient; every
   package except `SwiftVNCClient` is Apache-2.0. If we write plain VNC in Kotlin, the Android app can
   be Apache-2.0; if we use LibVNCClient over JNI, it must be GPL. Which do we want? Porting the
   Apache-2.0 Swift code to Kotlin keeps its copyright notices either way.
2. **Name, icon and colours.** *Partly resolved: this is a separate project with the package id
   `com.itsmatin.marionette.android`. Name, icon and colours are still open; the app uses its own
   icon and colours meanwhile.* May we use the name "Marionette", the icon (`App/Marionette/Resources/AppIcon.icon`,
   `Docs/images/icon.png`) and the accent colour? Is this an official port by Turing Software or a
   separate project that needs its own name and package id (the original id is `llc.turing.Marionette`)?
3. **Is plain VNC enough for a Mac in v1?** *Resolved: no. Apple SRP login and the encrypted
   session (Standard mode) are in v1, as section 8 says.* A Mac's logins other than SRP do not authenticate the
   Mac: DH (30) and VNC password (2, only when turned on). We did not check which logins a Mac
   offers to a client that answers `003.008`. This spec puts Apple Standard mode
   with SRP in v1 for that reason. Confirm, or accept a smaller v1 that is VNC-only with a "Not
   Secure" warning.
4. **SSH discovery.** *Resolved for v1: browse `_rfb._tcp` only, as the iOS code does.* The README says discovery finds "Macs and SSH servers", and `Info.plist` lists
   `_ssh._tcp`, but `Packages/MarionetteKit/Sources/MarionetteKit/BonjourDiscovery.swift` only browses `_rfb._tcp` in the code we read. Should the
   Android app browse `_ssh._tcp` too, and for what?
5. **HEVC 4:4:4 on Android.** Which target devices decode HEVC Range Extensions 4:4:4 in hardware? If
   almost none, is High Performance with H.264 (which freezes at the first lost packet until a
   keyframe) good enough to ship?
6. **Background behaviour.** Keep the original's "end after a short grace period, reconnect on return",
   or keep sessions alive with a foreground service (needs a notification and a service type
   justification for Play)?
7. **Several sessions.** The original allows several open sessions (one High Performance session per
   device). Is one session at a time acceptable for v1?
8. **Donations and review prompts.** Keep them on Android (Play Billing) or drop them?
9. **Local network permission.** *Resolved: `ACCESS_LOCAL_NETWORK`, a runtime permission that
   Android 17 enforces for apps that target API 37. It covers TCP to local addresses as well as
   mDNS, so sessions need it too. When it is denied, the library shows "Local Network Access Is
   Off" with Allow Access and Open Settings. A session that cannot reach its computer while it
   is off says so, with Open Settings and Help.* Confirm the exact Android permission and behaviour for our target
   SDK for mDNS and LAN connections, and the right text for the "Local Network Access Is Off" state.
10. **Adaptive quality in v1?** Without the `0x3f3` decoder, v1 is slow over Wi-Fi with weak signal
    and over the internet. Is that acceptable, or should Adaptive move into v1?
11. **Minimum Android version.** *Resolved: `minSdk 33` (Android 13).* `minSdk 29` was proposed.
12. **Hardware for testing.** The reference was verified against macOS 15.6, 26 and 27 Macs and
    Linux VNC servers (`Docs/test-machines.md`). Which Macs and Android devices will we test on?
