# DiPlay RTX

A personal build of [DiPlay](https://github.com/shihabal3amri/DiPlay) (GPLv3) for a TVS Apache RTX, adding **RTX bike knob mode**.

The bike sends the phone three media keys when you **long-press** its switches. In knob mode, DiPlay uses them to drive CarPlay's rotary-knob focus instead of the music:

| Bike (long press) | CarPlay |
| --- | --- |
| Next | Move the highlight forward |
| Previous | Move the highlight back |
| Play/Pause | Select |
| Play/Pause twice quickly | Back |
| Play/Pause three times quickly | CarPlay home |

During a call the keys keep their normal meaning (answer and hang up). Turn the mode off in **Settings → Vehicle → Wheel keys → RTX bike buttons control CarPlay** to use the buttons for music again.

The change is in `common/src/main/java/com/shilapi/xcertplay/RtxKnobMode.kt`, called from `CarPlayMediaKeys.send()`.

## Build

GitHub Actions (`.github/workflows/rtx-build.yml`) builds `DiPlay-RTX.apk` on every push to `main` and publishes it as a release. The APK installs as `com.shihab.diplay.hudtest`, next to the official DiPlay.

Source builds carry no CarPlay accessory identity. The workflow takes it from the official DiPlay release APK during the build; it is never committed. The built APK contains that identity, so **keep this repository private**. The workflow skips the release if the repository is public.

The earlier standalone RTX Buttons app is on the `rtx-buttons-app` branch.
