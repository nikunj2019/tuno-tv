# Indi TV for LG webOS

This preview targets consumer LG webOS TV 5.0 and newer. A packaged web app and a private on-TV JavaScript service share one IPK. The service handles HTTPS Stalker / Ministra portal API requests. It does not relay media. A portal that requires custom headers on the media URL, an unsupported codec or a separate DRM player may sign in but fail to play.

## Install wirelessly

1. On your TV, install Developer Mode from LG Apps. Sign in, enable Dev Mode Status, restart the TV, reopen Developer Mode and turn on Key Server.
2. Put your Android phone or computer on the same trusted Wi-Fi. Pair [webOS Dev Manager](https://github.com/webosbrew/dev-manager-desktop/releases) in Developer Mode with the TV IP address and case-sensitive passphrase. Keep the passphrase private. The [official LG CLI](https://webostv.developer.lge.com/develop/getting-started/developer-mode-app) is another option.
3. In Apps choose Install and select the IPK. Open Indi TV on the television. Enter your own registered MAC and optional provider serial. Successful login saves those values locally for automatic sign-in. Sign out to remove account data and viewing history.
4. Extend the session in LG Developer Mode while time remains. LG removes developer apps when Developer Mode expires and the TV reboots.

Live and on-demand groups follow the subscription. Use the arrows and OK or the Magic Remote pointer. Back leaves playback. Left and Right seek in supported titles. Sports Mix saves up to four choices for quick switching with Up and Down. [LG supports a single video at a time](https://webostv.developer.lge.com/faq/can-i-use-two-video-tags-at-the-same-time).

## Package and test

From the tv-shell directory, install LG CLI, Python 3, Node 20+ for local tests and the ar archive utility. CLI version 3.2.6 was used to build this release.

```sh
npm install --global @webos-tools/cli@3.2.6
ares-config --profile tv
python3 lg/package.py lg/dist/Indi-TV.ipk
ares-package -i lg/dist/Indi-TV.ipk
node --test lg/tests/*.test.js
python3 -m pip install playwright
python3 -m playwright install chromium
python3 lg/tests/smoke.py lg/dist/Indi-TV.ipk
```

Set CHROME to the executable path to use another Chromium install. The smoke test uses the adjacent android/indi/fixture.py and a simulated PalmServiceBridge. It needs the test-media clip, ar and a free local TCP port 18764. It exercises the app UI and media controls with synthetic data. It does not validate actual Luna authorization, the TV TLS stack, provider streams or TV decoder compatibility.

Source defaults are blank. The optional package.py argument `--portal https://portal.example.org/stalker_portal/c` prefills only the portal URL in a staging copy. Anyone with the IPK can read that URL. Never embed account credentials or a private access link.

LG webOSTV.js is distributed with its license in app/webOSTV-LICENSE.txt.
