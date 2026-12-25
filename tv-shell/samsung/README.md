# Indi TV for Samsung TV

An unsigned Tizen TV web widget for personal use with an authorized Stalker or Ministra account. This preview targets Tizen 5.0 and later, including the 2020 TU8000 family. The source has a blank portal and no preset account. It contains no channels or playable samples.

## Installation from an Android phone

1. Download the WGT file on the phone. Install the Android release of [Apps2Samsung](https://github.com/Apps2Samsung/Apps2Samsung/releases/latest), a third-party signing and installation app.
2. Connect the TV and phone to the same home network. Open the app on the phone and find its local IP address.
3. On a TU8000 open Home → Apps. Use the remote's number pad or the on-screen 123 keypad to enter 12345. Turn on Developer Mode, enter the phone's address in Host PC IP and confirm. Hold Power until the TV restarts and shows the Samsung logo.
4. Select the TV on the phone, then Install → Install a file and select the WGT. Sign in through Samsung if prompted to create the TV certificate. Keep a backup of the signing certificate for updates. Keep the account and private key on your device.
5. Launch Indi TV. Enter the MAC registered with the provider. A serial number is optional and should come from your provider. Try reconnecting after a cold restart to check persistence on your firmware.

Refer to the [installer FAQ](https://github.com/Apps2Samsung/Apps2Samsung/wiki/FAQ) for troubleshooting and to [Samsung's TV testing FAQ](https://developer.samsung.com/smarttv/develop/faq/application-testing.html) for deployment limitations. This is a development installation. Persistence through power loss, TV updates or a reset is unverified.

## Using the remote

- Press OK on a field to edit it. After entering a MAC, Done moves to Connect. On successful login the TV retains the details and reconnects on launch.
- Choose a group on Home to see its grid. Move up or down in a section's side menu to change groups. Right or OK opens the grid. Channel + and − page through it. Back returns from a title or a full-screen player.
- In Guide, select a channel to see its schedule and save it. Search combines portal results with matches from the channels already loaded. When no separate series catalog is available, the Series tab draws from recognized TV show and series groups in Movies.
- Left and Right seek in on-demand titles and live channels with a DVR window. Hold to increase the step. OK toggles pause on supported streams. Up and Down switch between loaded live channels.
- Sports Mix attempts four ordinary HTML video streams with one audio source. Use the arrows to move audio, OK to mute and Back to leave. Only try it if the account allows four streams. Samsung decoder capacity, stream formats and account rules may prevent some or all tiles from playing. There is no connection-limit override.
- Settings → Manage groups hides categories on this TV. Settings → Sign out removes the saved portal, history, hidden groups and favorites. Use Forget account on the login screen if automatic sign-in fails.

## Build and verify

Use Python 3.10+ and Node 20+. Run from the tv-shell directory. Pick a fresh output path for each build. The optional --portal argument accepts a plain HTTPS portal base URL only. Keep personalized packages and credentials out of source control.

```sh
python3 -B samsung/package.py Indi-TV-Samsung.wgt
python3 -B samsung/tests/package_check.py Indi-TV-Samsung.wgt
node --test samsung/tests/portal.test.js
node samsung/tests/player.test.js
node samsung/tests/mix.test.js
python3 -B samsung/tests/smoke.py Indi-TV-Samsung.wgt
```

The last test uses Python Playwright, a Chromium executable named chromium or specified by CHROME, and the sibling android/indi fixture and silent video. It exercises a keyboard-driven TV interface with simulated Samsung file and download APIs. Test data stays outside the WGT. It cannot verify TV signing, real hardware decoders or network behavior on a specific television.

## Data handling

The TV uses the portal directly. The packaged app uses Samsung DownloadRequest for the provider's required headers, reads responses in private temporary storage and deletes the files after use. A session token stays in memory. Artwork, stream links and redirects may use the provider's own hosts. A device's local app storage contains its saved login and viewing data until cleared. Use only a trusted portal and a trusted TV. No shared proxy, account administration service or analytics are included.
