# Indi TV preview

A native Android TV and Fire OS remote interface built on IPTVnator's Stalker request identity and URL helpers. The separate package is tv.indi.player.preview. Build with JDK 17 and Android SDK 35 from tv-shell/android using `bash gradlew -p indi testDebugUnitTest assembleDebug`. Install using `adb install indi/build/outputs/apk/debug/indi-debug.apk`. Signing keys on disposable runners vary across builds. A different key requires removal of an earlier preview, which clears its settings.

Use your provider's registered MAC and portal URL or choose **Try demo**. The demo uses silent, locally generated 10-second calibration clips with a moving progress line. No subscription or broadcast content is included. The optional local asset portal.json pre-fills setup. Never commit any personal configuration or signing keys. Clearing saved data suppresses defaults until a reinstall or app data reset. Use HTTPS where available. Cleartext HTTP connections are unencrypted.

- Press OK while watching to browse channels. Use left and right to move between groups, Menu to favorite, and Back to close.
- Hold OK to search. Live matches include current cached programs. The first movie and series results come from provider search.
- Sports Mix accepts two or four distinct channels. Use arrows for audio, OK for full screen and Menu to edit. Multiple live feeds require enough simultaneous connections, bandwidth and video decoders. Expansion keeps other streams connected.
- Movies and series have basic catalog lists and episode support. Some portals require an additional login or vendor-specific features beyond this MAC-based preview.

The automated smoke check uses an Android emulator with synthetic listings. Test real portal compatibility, hardware codecs and remote behavior on each target device.
