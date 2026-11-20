# RTX Buttons

Lets the TVS Apache RTX handlebar buttons control the Android phone used as a dashboard.

The bike already sends its music buttons to the phone over Bluetooth as normal media keys. This app acts as a music player so it receives those keys (instead of Spotify, for example), then turns each press into an action on the phone: swipe, back, home, tap, switch to last app, or open an app. No extra hardware is needed.

## Get the APK

**Option A: GitHub, no laptop setup**
1. Put this folder in a GitHub repository, including the hidden `.github` folder.
2. GitHub builds the app automatically. Open the repository → **Actions** → the latest "Build APK" run → download **RTXButtons-apk** at the bottom.
3. Unzip it to get `app-debug.apk`.

**Option B: Android Studio**
1. Open this folder in Android Studio (File → Open) and let Gradle sync.
2. Plug in the phone with USB debugging on, then press **Run**. Or use Build → Build APK(s).

## Set up on the dashboard phone

1. Install the APK. Allow "Install unknown apps" for your browser or file manager when asked.
2. Open **RTX Buttons** → **Start listening**, and allow notifications.
3. Tap **Turn on accessibility** → RTX Buttons → On.
   - On Android 13 and later, if the switch is greyed out ("Restricted setting"), go to Settings → Apps → RTX Buttons → ⋮ (top right) → **Allow restricted settings**, then try again.
4. Settings → Apps → RTX Buttons → Battery → **Unrestricted**, so the phone doesn't stop the app in the background.
5. Turn on **Test mode**, then press each bike button. Each press appears under "Last button presses", and new buttons are added to the list.
6. Choose an action for each button: left is a short press, right is a long press. Then turn Test mode off.

## Notes

- **A music app takes the buttons back.** When you play music in another app, that app becomes the one Android sends the buttons to. Tap **Reclaim buttons** in the notification or in the app to get them back.
- **Silent audio:** the app plays silence in a loop. That is how Android decides which app gets media buttons. Turn it off in the app if it causes problems.
- **Swipes and taps** go to the middle of the screen. "Swipe left" usually means next page or next card.
- **Long press** depends on the bike sending a hold. If a long press only ever registers as a short press, the bike sends press and release instantly, so use short presses only.
- **After a reboot,** the app starts again by itself. If it doesn't on your phone, open it once.
