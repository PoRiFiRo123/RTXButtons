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

- **Map**: Google Maps on the bike phone itself, with live traffic, your position and speed, dark and light. Search a place, or press and hold a spot, and the Google Maps app gives the turn-by-turn in two-wheeler mode. Open it from Home (Map button, or tap the speed dial), from the switcher's Map tile during CarPlay or Android Auto (Back returns to the phone's picture), or let it open 30 s after the bike starts when no phone has connected. Settings → Car → Map: theme, live traffic, open at bike start.

  Turn-by-turn is handed to the Google Maps app on purpose: Google's terms allow its in-app navigation SDK only in commercial apps, and rule out building a navigator from its map and directions services. For the same reason nothing else may draw a map in the app: no OpenStreetMap or Mapbox next to Google's.

- **Rides**: riding groups, trips and a live map of your riders, on Android MotoPlay and on the MotoPlay iPhone app (below).
  - Sign in with Google. Groups: create, edit, delete; invite by code, link (`https://motoplay-ride.vercel.app/#CODE`, which opens `motoplay://join/CODE`; page in `web/invite`) or QR; owner, admins and riders; remove riders, leave, hand the group over.
  - Trips: name, date and time, meeting point, stops and destination (picked on the map), notes; Going / Maybe / Not going; the owner, an admin or the trip's creator starts and ends it; past rides with each rider's distance, riding time, top speed and route.
  - Live map: everyone sharing, with name and speed, "last seen" when a signal is over 2 minutes old, Follow me and Show all riders, a warning when a rider is over 2 km from everyone else, and Regroup, Fuel stop and I'm stopping messages (also as notifications).
  - Sharing: automatic while a trip you didn't answer "Not going" to is live, or by hand for 30 min, 1 h or 2 h. It keeps working with the screen off (Android: a location foreground service with a Stop button; iPhone: background location) and stops when the trip ends or the timer runs out.
  - On the bike screen: during a live trip the switcher's Map tile opens the riders map (Back returns to CarPlay or Android Auto), and Home shows the trip with one tap to the map.
  - Map: Google Maps (Maps SDK for Android and for iOS). A trip's places open in Google Maps with one tap, and "Ride this route in Google Maps" takes the meeting point and stops along. Server: a Supabase project (`supabase/`), see Rides setup below.

Code: `vendor/diplay/common/.../RtxKnobMode.kt` (CarPlay), `vendor/diauto/app/.../aap/RtxKnobAa.kt` (Android Auto), `app/.../settings/RtxKnobSetting.kt` (the switch). Rows in `docs/VENDOR_CHANGES.md`.

### Riding extras (24 Dec 2026)

- **Reliable rides.** Every trip point goes to a file on the phone first and is sent when there is signal. Reminders half an hour before a trip and when it goes live (Android checks the server from its start time; iPhone goes by the planned time). Solo rides record by themselves with the bike (Android) or by hand.
- **On the bike.** Spoken alerts; Play/Pause then Next sends Regroup and Play/Pause then Previous sends Fuel stop, only while this phone shares a live trip (marker file `rtx_ride_chords`); touch lock in the switcher; nearest rider over CarPlay; full brightness by day; glove mode. Settings > Car > Riding.
- **Group rides.** Lead and sweep with the gap, hazards for 12 hours, rain at arrival time (Open-Meteo, non-commercial use, credited), fuel stops from your own mileage, shared costs with UPI links, ride cards, delete my track. Tracks are deleted after a year.
- **My bike.** Fuel, service, papers, parked spot and rides, on the phone and synced through `my_items` when signed in.
- **Group voice (beta).** WebRTC between phones, up to six; Supabase passes only the offers. There is no relay (TURN) server, so some mobile networks will not connect. While in a call the RTX buttons keep their normal meaning.
- **Updates.** The app checks this repository's releases. Build N is version 2.(N/100).(N%100); the APK must match `MotoPlay.apk.sha256` and the installed app's own signing key. If the key in the Actions cache is ever lost, updates are refused and the app must be reinstalled; keep a permanent key in the `MOTOPLAY_DEBUG_KEYSTORE_B64` secret to rule that out.

## Build

`.github/workflows/motoplay-build.yml` builds `MotoPlay.apk` on every push to `main` and publishes it as a release. Source builds carry no CarPlay identity; the workflow takes it from the official DiPlay release during the build. It is never committed.

### Rides setup (once)

1. Create a Supabase project named **MotoPlay** (free plan is fine).
2. Google Cloud console → APIs & Services → Credentials → Create OAuth client ID → **Web application**. Authorised redirect URI: `https://<project-ref>.supabase.co/auth/v1/callback`.
3. In this repository's Settings → Secrets and variables → Actions add the secrets `SUPABASE_ACCESS_TOKEN` (Supabase → Account → Access Tokens, starts `sbp_`), `GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET`; if the Supabase account has other projects, also the variable `SUPABASE_PROJECT_REF`.
4. Push or re-run the workflow. Its `cloud` job tests the schema on a throwaway PostgreSQL (`supabase/tests/run.sh`), applies `supabase/migrations`, switches on Google sign-in with `motoplay://auth-callback` as the return address, and gives the project URL and public key to both apps. Without the token the apps build as before and Rides says it isn't set up.

Everything the apps may do is enforced in the database (row level security and functions in `supabase/migrations/0001_rides.sql`); the public key in the apps grants nothing by itself.

### Android Auto on this phone (experimental)

Home > **Android Auto on this phone** runs the phone's own Android Auto inside MotoPlay, with no second phone. It needs Android Auto's head unit server: in Android Auto's settings tap Version 10 times, allow developer settings, then the menu > Start head unit server (again after every phone restart). Turn the button off in Settings > Connection. The button is missing where Android Auto isn't installed or can't run a car session. CarPlay has no such mode: Apple only lets an iPhone show CarPlay on another device, so CarPlay always needs an iPhone connected to this one.

### Map type

Settings > Map type: the **free map** (default; OpenStreetMap data drawn by MapLibre from openfreemap.org, no key or account) or **Google Maps**, offered only when its key is in the build. The whole app uses one at a time: Google's terms don't let its map sit beside another. Live traffic is Google only; directions always open the Google Maps app. The credit line on the free map must stay.

### Google Maps setup (once, optional)

1. In Google Cloud (the project with the sign-in client is fine), link a billing account and enable **Maps SDK for Android** and **Maps SDK for iOS**.
2. Create two API keys. Restrict one to Maps SDK for Android, and to the app: package `com.nishit.motoplay` with the SHA-1 the build prints in "Build MotoPlay debug APK". Restrict the other to Maps SDK for iOS only: the sideloader may change the iPhone app's bundle ID, so a bundle restriction could blank the map.
3. Add them as the repository secrets `GOOGLE_MAPS_ANDROID_KEY` and `GOOGLE_MAPS_IOS_KEY` and run the build again.

Both keys can be read out of the apps; the restrictions are what protect them. A budget alert on the billing account is a good idea too.

### MotoPlay for iPhone

`apple/` is a native SwiftUI app (iOS 18+, Liquid Glass on iOS 26) with Rides: the same groups, trips, live map and sharing, on the same server. The `ios` job builds it on macOS (`xcodegen`, unsigned archive, ad-hoc signed `MotoPlay.ipa`), runs its unit tests and takes simulator screenshots; on `main` the .ipa is attached to the same release as the APK. Install it with the Pi's sideloader and a free Apple ID (one app slot; free-ID apps expire after 7 days and are re-signed by the sideloader).

Earlier work: `diplay-rtx` branch (DiPlay with knob mode), `rtx-buttons-app` branch (standalone button app).

## License

AGPL-3.0, as CarLink. If you share the app with anyone, you must also offer them this source code.
