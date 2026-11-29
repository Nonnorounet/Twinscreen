# Twinscreen

Mirror an Android phone on an Android tablet: same proportions (or true physical size), touch control, sound, and file sharing both ways. One APK for both devices.

## Install
Download `Twinscreen.apk` from **Releases** (built automatically on every push) and install it on the phone and the tablet.

## Use
**Phone:** open Twinscreen → *Phone — share this screen* → allow sound + screen sharing (choose *Entire screen*). A 6-digit PIN appears.

**Tablet:** open Twinscreen → *Tablet — show a phone* → tap the phone in the list (or *I'm on the phone's hotspot*, or type its address) → enter the PIN → *Connect*.

### Network
- Same Wi-Fi for both, **or**
- turn on the phone's hotspot and connect the tablet to it. The phone keeps mobile data and the tablet gets internet through the hotspot. (Android doesn't let apps switch on the hotspot, so there's a shortcut button to its settings.)

### Touch control (one-time, on the phone)
*Enable touch control* → Accessibility → Twinscreen → on.
If it's greyed out (sideloaded app): Settings → Apps → Twinscreen → ⋮ → *Allow restricted settings*, then try again.
One finger is live (tap, drag, scroll, long press). Two-finger gestures (pinch) play back when you lift your fingers.

### Mirror bar (tablet)
◁ back · ○ home · ▢ recents · ⌄ notifications · **Fit / 1:1** (true size, with −/+ fine-tuning) · 🔊 sound · 📎 send files · ✕ close.
The bar hides after 4 s; tap ••• to bring it back.

### Files
📎 in the mirror, *Send files* on either device, or **Share → Twinscreen** from any app. Received files go to **Downloads/Twinscreen**.

## Security
- A new random PIN for every sharing session, only shown on the phone.
- The PIN is checked with SPAKE2 (a password-authenticated key exchange), so it's never sent over the network and can't be guessed offline from captured traffic.
- After 3 wrong PINs, connections are refused for 30 s, then 60 s, 120 s…
- Everything after pairing (video, sound, touches, files) is encrypted with AES-256-GCM.
- Only one tablet at a time.

## Build
GitHub Actions (`.github/workflows/build.yml`) builds a signed release APK and publishes it as a Release. Requires no setup.
