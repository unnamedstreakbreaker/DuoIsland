# Duo Island

A private, iOS-style Dynamic Island for the Galaxy Z Fold7 (works on any Android 12+ phone with a punch-hole camera).

- Sits on the punch-hole camera of whichever screen is active and re-centres itself when you fold or unfold.
- **Live activities:** music (album art, animated waveform, scrubber, play/pause/skip), calls (live timer), charging.
- **Alerts:** new notifications drop out of the island and fold back in.
- **Gestures:** tap to expand or open, long-press to expand, swipe up to dismiss, tap anywhere else to collapse.
- Spring physics tuned to iOS feel; content is laid out at its final size so nothing reflows mid-animation.

## Privacy

- No `INTERNET` permission. CI fails the build if one ever appears in the release APK.
- The accessibility service has `canRetrieveWindowContent=false`, so it can draw but cannot read your screen.
- Notification content is held in memory only. Nothing is written to disk, logged (logs are stripped in release builds), or backed up.
- No analytics, Firebase, or Play Services dependencies.

## Install on the Fold7

1. Download `DuoIsland-latest.apk` from the `apk` branch (or the latest Release) and install it.
2. Open Duo Island and tap **Turn on** for **Notification access**.
3. Tap **Turn on** for **Accessibility service**. If the switch is greyed out, go to App info → ⋮ → **Allow restricted settings**, then try again.
4. Optional: in Settings → Notifications → Notification pop-up style, choose **Brief** or turn pop-ups off so you don't get two alerts.

## Build

Push to `main`. GitHub Actions builds the APK, checks its permissions, takes emulator screenshots into `screenshots/`, and publishes the APK.
To build locally, open the folder in Android Studio.
