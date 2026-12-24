# Indi TV preview

A native Android TV and Fire OS remote interface built on IPTVnator's Stalker request identity and URL helpers. The separate package is tv.indi.player.preview. Build with JDK 17 and Android SDK 35 from tv-shell/android using `bash gradlew -p indi testDebugUnitTest assembleDebug`. Install using `adb install indi/build/outputs/apk/debug/indi-debug.apk`. Signing keys on disposable runners vary across builds. A different key requires removal of an earlier preview, which clears its settings.

Use your provider's registered MAC and portal URL. The app opens the configured portal automatically. No subscription or broadcast content is included. The optional local asset portal.json sets the initial portal. Never commit any personal configuration or signing keys. Clearing saved data suppresses defaults until a reinstall or app data reset. Use HTTPS where available. Cleartext HTTP connections are unencrypted.

- Press OK while watching to browse channels. Left returns to the searchable group list. Right or OK opens the selected group. Press Menu to favorite a channel. Back returns to your previous view.
- Hold OK to search. Live matches include current cached programs. The first movie and series results come from provider search.
- Sports Mix accepts two or four distinct channels. When no allowance is reported, One stream is the default. The arrows select a tile. OK switches to a different game or expands the active game. Switching closes the existing player before requesting the new one. Press Menu to edit the mix.
- If your plan permits more streams, toggle One stream to Multi-live. A stated account limit below the chosen layout size disables that choice. Multi-live needs enough connections, bandwidth and decoders. Arrows move sound, OK expands and keeps the other streams connected, and Play/Pause switches to One stream. The grid does not automatically restart failed feeds. Select a failed tile and press OK to retry it manually.
- Browse posters and portal-defined groups for movies and series. When the portal has no separate series list, shows are drawn from Video Club groups. Use Settings to switch from Fit to Fill if you prefer a cropped picture on non-widescreen displays. Some portals require an additional login or vendor-specific features beyond this MAC-based preview.

The automated smoke check uses an Android emulator with synthetic listings. Test real portal compatibility, hardware codecs and remote behavior on each target device.
