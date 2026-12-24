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
- **Look**: the same as Room Lights and Paisa Pulse. The iOS system palette (true black or grouped gray canvas, solid cards with 22dp corners), one accent colour you pick (Settings → General → Accent colour: eight presets or a custom hue), light and dark following the phone unless Settings forces one. Glass (Haze 2) only on controls that float: the tab bar (Home, Rides, Settings), round buttons and the map's controls. Never over the projected picture; lite rendering keeps it flat.
- **Bike** group in Settings → Car: pick the bike's Bluetooth; MotoPlay opens and connects your last phone when the bike turns on, and stops when it has been off for 20 seconds.
- **Heat and battery guard**: notifications when the phone gets hot (offers a lighter picture or Stop) or the battery runs low off the charger.
- **Riding dashboard**: Home's dial shows GPS speed, the time, battery and phone temperature while no phone is connected.

- **Ride map**: a neon, game-style 3D map (dark and light, 3D buildings, live traffic, a flowing route line) with place search, a route preview and turn-by-turn with spoken directions, on the bike phone itself, no phone needed. Open it from Home (Map button, or tap the speed dial), from the switcher's Map tile during CarPlay or Android Auto (Back returns to the phone's picture), or let it open 30 s after the bike starts when no phone has connected. Settings → Car → Ride map: theme, map motion (Off, Calm, Lively), spoken directions, open at bike start, clear recent places. Touch only; the RTX buttons keep controlling CarPlay and Android Auto.

  It uses Mapbox (Navigation SDK 3.37.1, Search Box API, Mapbox Streets and Traffic tiles; the free tier covers one rider). The build includes it only when the repository has two secrets: `MAPBOX_DOWNLOADS_TOKEN` (a secret token, `sk.…`, with the Downloads:Read scope) and `MAPBOX_ACCESS_TOKEN` (the public token, `pk.…`). Without them the APK is built as before and the map screen says what it needs. Code: `app/src/ridemapOn` (with Mapbox), `app/src/ridemapOff` (stand-in), `app/src/main/.../ui/ridemap` and `settings/RideMapPrefs.kt` (shared); map colours in `scripts/ridemap_styles.py`.

- **Rides**: riding groups, trips and a live map of your riders, on Android MotoPlay and on the MotoPlay iPhone app (below).
  - Sign in with Google. Groups: create, edit, delete; invite by code, link (`motoplay://join/CODE`) or QR; owner, admins and riders; remove riders, leave, hand the group over.
  - Trips: name, date and time, meeting point, stops and destination (picked on the map), notes; Going / Maybe / Not going; the owner, an admin or the trip's creator starts and ends it; past rides with each rider's distance, riding time, top speed and route.
  - Live map: everyone sharing, with name and speed, "last seen" when a signal is over 2 minutes old, Follow me and Show all riders, a warning when a rider is over 2 km from everyone else, and Regroup, Fuel stop and I'm stopping messages (also as notifications).
  - Sharing: automatic while a trip you didn't answer "Not going" to is live, or by hand for 30 min, 1 h or 2 h. It keeps working with the screen off (Android: a location foreground service with a Stop button; iPhone: background location) and stops when the trip ends or the timer runs out.
  - On the bike screen: during a live trip the switcher's Map tile opens the riders map (Back returns to CarPlay or Android Auto), and Home shows the trip with one tap to the map.
  - Map: free OpenStreetMap data with CARTO's light or dark tiles (osmdroid on Android, MapKit on iPhone). Server: a Supabase project (`supabase/`), see Rides setup below.

Code: `vendor/diplay/common/.../RtxKnobMode.kt` (CarPlay), `vendor/diauto/app/.../aap/RtxKnobAa.kt` (Android Auto), `app/.../settings/RtxKnobSetting.kt` (the switch). Rows in `docs/VENDOR_CHANGES.md`.

## Build

`.github/workflows/motoplay-build.yml` builds `MotoPlay.apk` on every push to `main` and publishes it as a release. Source builds carry no CarPlay identity; the workflow takes it from the official DiPlay release during the build, and only when this repository is private. It is never committed. The repository is public, so builds carry no CarPlay identity (no CarPlay); make it private again to get CarPlay builds.

### Rides setup (once)

1. Create a Supabase project named **MotoPlay** (free plan is fine).
2. Google Cloud console → APIs & Services → Credentials → Create OAuth client ID → **Web application**. Authorised redirect URI: `https://<project-ref>.supabase.co/auth/v1/callback`.
3. In this repository's Settings → Secrets and variables → Actions add the secrets `SUPABASE_ACCESS_TOKEN` (Supabase → Account → Access Tokens, starts `sbp_`), `GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET`; if the Supabase account has other projects, also the variable `SUPABASE_PROJECT_REF`.
4. Push or re-run the workflow. Its `cloud` job tests the schema on a throwaway PostgreSQL (`supabase/tests/run.sh`), applies `supabase/migrations`, switches on Google sign-in with `motoplay://auth-callback` as the return address, and gives the project URL and public key to both apps. Without the token the apps build as before and Rides says it isn't set up.

Everything the apps may do is enforced in the database (row level security and functions in `supabase/migrations/0001_rides.sql`); the public key in the apps grants nothing by itself.

### MotoPlay for iPhone

`apple/` is a native SwiftUI app (iOS 18+, Liquid Glass on iOS 26) with Rides: the same groups, trips, live map and sharing, on the same server. The `ios` job builds it on macOS (`xcodegen`, unsigned archive, ad-hoc signed `MotoPlay.ipa`), runs its unit tests and takes simulator screenshots; on `main` the .ipa is attached to the same release as the APK. Install it with the Pi's sideloader and a free Apple ID (one app slot; free-ID apps expire after 7 days and are re-signed by the sideloader).

Earlier work: `diplay-rtx` branch (DiPlay with knob mode), `rtx-buttons-app` branch (standalone button app).

## License

AGPL-3.0, as CarLink. If you share the app with anyone, you must also offer them this source code.
