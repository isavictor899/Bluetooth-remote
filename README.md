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

## PAN mode (if keyboard mode won't connect)
If the laptop only connects to the phone as a network (Bluetooth PAN / tethering), use the laptop server instead:
1. Install Node.js on the laptop, copy `laptop/server.js` and run `node server.js` (Linux: `sudo apt install xdotool` first).
2. Windows: when the firewall asks, tick **both Private and Public** networks — Bluetooth PAN is often treated as Public.
3. Connect the laptop to the phone over Bluetooth PAN.
4. In the app tap **Find laptop (PAN)**. If it isn't found, long-press the button and type the IP that server.js prints.

The app remembers the laptop, so next time it reconnects on its own.

## Files (PAN mode)
Tap **📁 Files** to browse the laptop's drives (C:, D: ...) and tap a video or song to open it in the default player. Only media files are shown. The app reopens the last folder you used; long-press **Files** to go back to the drive list.

## Player & speed
Tap **🎬 Player** to choose VLC or 5KPlayer; buttons send the right keys for that player.
- VLC: 🐢 Slower `[`, 1x `=`, 🐇 Faster `]`, Full `F`.
- VLC subtitles: 💬 Subs `V` (next track / off), 💬 Earlier `G`, 💬 Later `H` (50 ms steps).
- 5KPlayer: Full sends `Enter`. 5KPlayer has no speed/subtitle shortcuts, so the server right-clicks the video and walks its menu with arrow keys (Speed = 9th item, Subtitle = 7th). Slower/Faster step through 0.5x–2x, 1x resets, long-press 1x to pick an exact speed. 💬 Subs opens a picker (off / track 1–8). Earlier/Later aren't available in 5KPlayer. Needs PAN mode.

When you tap a video in Files, the app asks which player to open it with (VLC, 5KPlayer or the default). The server finds installed players automatically; if one is missing, set its path in `PLAYER_PATHS` at the top of `server.js`.

Keep the app open while watching; closing it drops the connection.
