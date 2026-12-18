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

| Play/Pause four times quickly | Stop CarPlay or Android Auto |

During a call the keys work as usual. Switch it off in **Settings → Car → RTX bike buttons control the screen** to use the buttons for music.

- **Stop button over CarPlay and Android Auto**: a red Stop bubble rides under the switcher bubble. Tap once to arm it ("Stop?"), tap again within 3 seconds to stop.
- **Liquid Glass**: MotoPlay's own screens use real refraction and blur (Haze 2 Glass) over a soft colour canvas. Never over the projected picture; lite rendering keeps the flat look.
- **Bike** group in Settings → Car: pick the bike's Bluetooth; MotoPlay opens and connects your last phone when the bike turns on, and stops when it has been off for 20 seconds.
- **Heat and battery guard**: notifications when the phone gets hot (offers a lighter picture or Stop) or the battery runs low off the charger.
- **Riding dashboard**: Home's dial shows GPS speed, the time, battery and phone temperature while no phone is connected.

- **Ride map**: a neon, game-style 3D map (dark and light, 3D buildings, live traffic, a flowing route line) with place search, a route preview and turn-by-turn with spoken directions, on the bike phone itself, no phone needed. Open it from Home (Map button, or tap the speed dial), from the switcher's Map tile during CarPlay or Android Auto (Back returns to the phone's picture), or let it open 30 s after the bike starts when no phone has connected. Settings → Car → Ride map: theme, map motion (Off, Calm, Lively), spoken directions, open at bike start, clear recent places. Touch only; the RTX buttons keep controlling CarPlay and Android Auto.

  It uses Mapbox (Navigation SDK 3.37.1, Search Box API, Mapbox Streets and Traffic tiles; the free tier covers one rider). The build includes it only when the repository has two secrets: `MAPBOX_DOWNLOADS_TOKEN` (a secret token, `sk.…`, with the Downloads:Read scope) and `MAPBOX_ACCESS_TOKEN` (the public token, `pk.…`). Without them the APK is built as before and the map screen says what it needs. Code: `app/src/ridemapOn` (with Mapbox), `app/src/ridemapOff` (stand-in), `app/src/main/.../ui/ridemap` and `settings/RideMapPrefs.kt` (shared); map colours in `scripts/ridemap_styles.py`.

Code: `vendor/diplay/common/.../RtxKnobMode.kt` (CarPlay), `vendor/diauto/app/.../aap/RtxKnobAa.kt` (Android Auto), `app/.../settings/RtxKnobSetting.kt` (the switch). Rows in `docs/VENDOR_CHANGES.md`.

## Build

`.github/workflows/motoplay-build.yml` builds `MotoPlay.apk` on every push to `main` and publishes it as a release. Source builds carry no CarPlay identity; the workflow takes it from the official DiPlay release during the build, and only when this repository is private. It is never committed. **Keep this repository private.**

Earlier work: `diplay-rtx` branch (DiPlay with knob mode), `rtx-buttons-app` branch (standalone button app).

## License

AGPL-3.0, as CarLink. If you share the app with anyone, you must also offer them this source code.
