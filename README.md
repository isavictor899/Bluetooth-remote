# Phone Remote

Turns an Android phone (9+) into a Bluetooth media remote for a laptop. The phone appears to the laptop as a Bluetooth keyboard, so nothing is installed on the laptop.

## Get the APK
Every push builds the app with GitHub Actions. Open the **Releases** page on your phone, download `PhoneRemote.apk` from the newest build and install it (allow "Install unknown apps" for your browser).

## Pair (one time)
1. If the phone and laptop were paired before, remove the pairing on both.
2. Open Phone Remote and allow the Bluetooth permissions.
3. Tap **Make visible**.
4. On the laptop, add a Bluetooth device and pick your phone. On Windows: Settings → Bluetooth & devices → Add device → Bluetooth.
5. In the app, tap **Connect** and choose the laptop.

## Buttons
- Play/pause, next, previous, volume, mute: system media keys, work in any player.
- Seek ⏪/⏩ (arrow keys), Full (F), Space: go to the active window, so click the video once first.

Keep the app open while watching; closing it drops the connection.
