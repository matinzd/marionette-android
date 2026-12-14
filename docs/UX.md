# Session and app UX audit

This list comes from testing the release build on a phone connected to a Mac, and on the emulator
with the demo computer and a VNC server. The highest priority is first. Effort: S is under a day,
M is one to three days, L is more.

Status: **done** items are in this round; **not done** items are ideas for later.

## What we saw

- In landscape, the status bar and the gesture handle stay on screen. The remote screen is
  letterboxed with wide black bars, and the floating control strip sits on top of the picture.
- Pinch to zoom exists, but it is hard to find and it often does not work. A two-finger gesture
  became a scroll when the middle point of the fingers moved past the touch slop, and it became a
  zoom only after the spread changed by 15%. After it was a scroll, it could never become a zoom.
  Real pinches drift, so the remote computer got scroll events and the picture did not zoom.
  On the emulator, a pinch of 1.6x that moved 120 px made the demo say "Scroll: Left", with no zoom.
- Zoom has no feedback. There is no zoom level, no "back to fit" gesture, and pinching in at fit
  does nothing.
- While zoomed, the picture is drawn outside its box, under the status bar.
- The keyboard makes the picture smaller, because the box is padded by the IME inset.
- Every zoom or pointer step recomposes the whole session screen.

## Priorities

| # | Problem | Idea | Why | Effort | Status |
|---|---------|------|-----|--------|--------|
| 1 | Pinch turns into a scroll, so zoom seems missing | Classify two fingers by spread change compared with travel. A scroll can still become a zoom. Pan with the fingers while zooming. Apply the full change from the start of the pinch, so the picture stays under the fingers. | Zoom is the main way to read a big desktop on a phone. | S | done |
| 2 | Status bar and gesture handle take space and distract | Immersive full screen while connected: hide the system bars, swipe from an edge shows them for a short time. A "Full screen" switch in More, stored as `session.fullScreen` (on by default on Android). | Gives back about 10% of the height in landscape. | S | done |
| 3 | Wide black bars in landscape | Zoom modes: Fit, Fill and Actual size, applied again after a rotation. Stored as `session.zoomMode`. A zoom button on the strip changes the mode. | Fill uses the whole screen. Fit shows all of the desktop. | M | done |
| 4 | The strip covers the remote screen | The strip docks in the free space next to the picture: a column at the side in landscape, a row at the bottom in portrait. The picture fits in the space that is left. | No content is hidden by default, and on most phones the picture does not get smaller. | M | done |
| 5 | The strip cannot be hidden or moved | A collapse button makes it a small handle that fades after 4 s (not with TalkBack on). Drag the grip to any edge, or pick the edge in More > Controls position. Stored as `session.controlsCollapsed` and `session.controlsEdge`. | People choose between more picture and quick controls. | M | done |
| 6 | No quick way to zoom to a spot and back | Two-finger double tap: zoom in at the fingers, or back to the zoom mode. The right click of a two-finger tap waits about 300 ms to see if a second tap follows. | A one-finger double tap must stay a double click, so it cannot zoom. iOS Marionette delays the secondary click in the same way. | S | done |
| 7 | Zoom has no feedback | A small chip with the zoom percent while zooming, and a short hint on the first session. | People learn that zoom exists and where they are. | S | done |
| 8 | The keyboard shrinks the picture | The keyboard covers part of the view but does not change the scale. The view pans so the pointer stays above the keyboard and key bar. | Text stays the same size while typing, and the caret stays in view. | M | done |
| 9 | Pan stops when the finger lifts | Fling with decay when panning a zoomed picture in touch mode, clamped at the edges. | Feels like every other zoomable view on Android. | S | done |
| 10 | Gestures are not explained | A one-time hint card on the first connected session: pinch, two-finger scroll, long press, two-finger double tap. Stored as `hints.gestures`. | Discoverability without a tutorial. | S | done |
| 11 | No feel for a click or right click | Haptic feedback on long press (right click or drag start). | Confirms an action that has no other signal on a slow link. | S | done |
| 12 | Whole screen recomposes on every zoom or pointer step | Keep the viewport and the pointer in their own state, read only while drawing. Clip the picture to its box. | Smoother pinch and pan; nothing drawn under bars. | S | done |
| 13 | Trackpad mode shows no pointer on servers that send no cursor shape | Plain VNC now asks for the pointer's shape (RichCursor and XCursor), as the Mac session does, so the app draws it at once and knows when there is none. In trackpad mode, with no shape, a pointer the Mac has not hidden, and a server that does not paint its own (the demo does), a plain black and white arrow from the iOS app marks the pointer. | In trackpad mode the pointer is the only way to aim. | S | done |
| 14 | Taps in touch mode are not precise at fit | From the moment a long press is recognised until the finger lifts, a round loupe 112dp across shows the picture under the finger at twice its scale (at least one view pixel for each Mac pixel), with a cross on the pixel a click or drag goes to. It sits above the finger, goes below it near the top, and moves in at the sides; it stays above the keyboard. Touch mode only, not view-only. The iOS app has no loupe, so this one is new. | Small Mac targets at fit scale are smaller than a finger. | M | done |
| 15 | Zoom does not follow the pointer in touch mode | While a long-press drag holds the button within 44dp of an edge of a zoomed picture (the keyboard's top counts as the bottom edge), the picture moves at up to 900dp a second, faster nearer the edge, only where there is more to bring in. Each frame the held button goes to what is now under the resting finger. The speed curve and the 100 ms cap on a late frame are the iOS app's. | Lets a drag go past the visible part of the screen. | M | done |
| 16 | No feel for the connection | More shows a Connection section, live while it is open: screen updates a second (counted from the updates that came; the answer to a probe changes nothing and is not counted) and the round trip. Plain VNC measures the round trip: when a wait for data finds nothing after 1 s of quiet, the app asks for one pixel, which the server must answer, and times the answer. Probes stop while the app is in the background. A Mac session gives no way to measure one, so More says so. A "Weak Connection" mark (with a dot on the folded handle) comes onto the strip, off the picture as the open lock is, when nothing at all has come for 6 s: a still screen sends no frames, so stopped frames alone are not a weak link, but a Mac sends a status every 2.1 s and a VNC server answers the probe. Tapping it says how long. While the link is weak, More shows no round trip, because an old one says nothing about the link now; on plain VNC it says "Round trip: measured when the screen is still". A rotation or a fold does not reset the silence; a stay in the background does not count. Not measured in the background or in the demo. | Explains a slow session. | M | done |
| 17 | Display switch is deep in More | When the Mac has more than one display, a display button sits on the strip (it never goes into More; its room is kept). A badge shows the number of the display in view (TalkBack hears the button's state, not the badge), and its menu chooses All Displays or one display. The list left More. Not checked on a device: neither the demo nor the test server has two displays. | Faster on multi-display Macs. | S | done |
| 18 | Tablets and foldables use the phone layout | From Material's expanded width (840dp) on a window at least 480dp high (`currentWindowAdaptiveInfoV2()` from material3-adaptive 1.3.0; a phone on its side stays as it was) each strip button gets a short label under its icon, 80dp wide and at least 56dp high, so it grows with a large font. In landscape with the keyboard up, the strip shares a row with the key bar and has no labels, so the key bar keeps its keys. The room kept for the strip (80dp at the bottom or top, 104dp at a side) and its overflow into More follow the larger buttons. A fold or hinge that splits the window (WindowManager's FoldingFeature, separating or occluding) and would cross the strip moves the strip and its handle to the half after it, as the iOS app keeps the strip on one half. Checked on a Pixel 9 Pro Fold emulator, open and half open, and at 1280×800dp at the bottom and the right edge. | Uses the space; follows Material breakpoints. | M | done |
| 19 | The library is a plain list | The cards already had the last picture of the screen, an "On This Network" line and a long-press menu (also behind the card's More button) with Connect, Edit, Duplicate and Delete. New: a green status dot at the thumbnail's upper trailing corner for a saved computer found on this network, 12dp with a ring of the card's colour, in the iOS app's light and dark greens. It is hidden from TalkBack, which already hears the text line. Checked by an instrumented test; the emulator finds nothing on the network, so there is no screenshot. | Faster to recognise a computer. | M | done |
| 20 | Material 3 Expressive components | Compose BOM 2026.12.00 brings Material 3 1.5.0 (stable), which needs Android Gradle plugin 9.1 and Gradle 9.3.1. The strip is now a `HorizontalFloatingToolbar` or `VerticalFloatingToolbar`, always expanded (folding is still the handle). The grip and Hide sit at the two ends of the toolbar's content, outside the part that scrolls, so they never scroll away (in the toolbar's own leading and trailing slots, Material's layout let a long middle push Hide out); dragging to an edge, folding, overflow into More and the open lock work as before. | Less custom code, standard motion. | S | done |
| 21 | In landscape the "Not Secure" chip covers the top of the remote screen (for example the menu bar) | On connect the "Not Secure" banner shows for 4 s (10 s with TalkBack on, and TalkBack reads it once), then fades. An open lock in the error colour stays on the strip, also over the keyboard, and never goes into More. Tapping it opens a dialog that says what an unencrypted session means. The folded handle has an error dot that does not fade, and TalkBack hears "Show Controls. Not Secure". A reconnection does not show the banner again. The "Connected Without Encryption" and "Password Not Saved" notices and the Reconnecting chip stay as they were: the notices can be dismissed and the chip is short-lived. | Gives back the top of the picture, and the warning stays in sight. | S | done |

## Gesture choices

- **One-finger double tap stays a double click.** A tap sends its click when the finger lifts, so
  two quick taps are a double click on the remote computer. Zooming on a one-finger double tap
  would break that or delay every click.
- **Two-finger double tap zooms.** A two-finger tap is a right click, so its click now waits about
  300 ms. This is the same trade-off iOS Marionette makes for smart zoom.
- **Pinch never goes to the remote computer.** It only zooms the local view, in view-only sessions
  too.
