# MotoPlay

Nishit's personal build of [CarLink](https://github.com/F-e-n-y-x/CarLink) (AGPL-3.0) for a TVS Apache RTX: one app on the bike's dashboard phone. An iPhone gets **CarPlay** (DiPlay engine) and an Android phone gets **Android Auto** (DiAuto engine), by cable or wirelessly.

## What MotoPlay changes

- **Name, app ID and icon:** MotoPlay, `com.nishit.motoplay`, a wheel-and-play mark. Code packages keep CarLink's names (`com.carlink.*`).
- **RTX knob mode** (on by default). The bike sends the phone three media keys when you **long-press** its switches:

| Bike (long press) | CarPlay and Android Auto |
| --- | --- |
| Next | Move the highlight forward |
| Previous | Move the highlight back |
| Play/Pause | Select |
| Play/Pause twice quickly | Back |
| Play/Pause three times quickly | Home screen |

During a call the keys work as usual. Switch it off in **Settings → Car → RTX bike buttons control the screen** to use the buttons for music.

Code: `vendor/diplay/common/.../RtxKnobMode.kt` (CarPlay), `vendor/diauto/app/.../aap/RtxKnobAa.kt` (Android Auto), `app/.../settings/RtxKnobSetting.kt` (the switch). Rows in `docs/VENDOR_CHANGES.md`.

## Build

`.github/workflows/motoplay-build.yml` builds `MotoPlay.apk` on every push to `main` and publishes it as a release. Source builds carry no CarPlay identity; the workflow takes it from the official DiPlay release during the build, and only when this repository is private. It is never committed. **Keep this repository private.**

Earlier work: `diplay-rtx` branch (DiPlay with knob mode), `rtx-buttons-app` branch (standalone button app).

## License

AGPL-3.0, as CarLink. If you share the app with anyone, you must also offer them this source code.
