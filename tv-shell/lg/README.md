# Indi TV for LG webOS

This preview targets consumer LG webOS TV 4.x and newer. A packaged web app and a private on-TV JavaScript service share one IPK. The service handles HTTPS Stalker / Ministra portal API requests. It does not relay media. A portal that requires custom headers on the media URL, an unsupported codec or a separate DRM player may sign in but fail to play.

## Install wirelessly

1. On your TV, install Developer Mode from LG Apps. Sign in, enable Dev Mode Status, restart the TV, reopen Developer Mode and turn on Key Server.
2. Put your Android phone or computer on the same trusted Wi-Fi. Pair [webOS Dev Manager](https://github.com/webosbrew/dev-manager-desktop/releases) in Developer Mode with the TV IP address and case-sensitive passphrase. Keep the passphrase private. The [official LG CLI](https://webostv.developer.lge.com/develop/getting-started/developer-mode-app) is another option.
3. In Apps choose Install and select the IPK. Open Indi TV on the television. Enter your own registered MAC and optional provider serial. Successful login saves those values locally for automatic sign-in. Sign out to remove account data and viewing history.
4. Extend the session in LG Developer Mode while time remains. LG removes developer apps when Developer Mode expires and the TV reboots.

Live and on-demand groups follow the subscription. Use the arrows and OK or the Magic Remote pointer. Back leaves playback. Left and Right seek in supported titles. Sports Mix saves up to four choices for quick switching with Up and Down. [LG supports a single video at a time](https://webostv.developer.lge.com/faq/can-i-use-two-video-tags-at-the-same-time).

## Package and test

From the tv-shell directory, install LG CLI, Python 3, Node 20+ for local tests and the ar archive utility. CLI version 3.2.6 was used to build this release.

```sh
npm install --global @webos-tools/cli@3.2.6 esbuild@0.28.0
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


## LG 4.x compatibility in 0.1.1

Packaging transpiles the browser code for Chromium 53 and copies the build version of Node's bundled public Mozilla certificate list for the legacy Node 0.12 service. Use an up-to-date, trusted Node build. The service validates the original server hostname, uses TLS 1.2 on 0.12, and handles the Stalker prehash locally when SubtleCrypto is unavailable. No certificate verification is bypassed. The TV media decoder has its own certificate and codec support.

## Optional iPhone renewal

The iPhone script is separate from the IPK. No renewal link belongs in this repository, a chat, or a shared shortcut.

1. Use the paired webOS Dev Manager on a computer or Android device. In Info, choose Renew automatically and obtain the private LG HTTPS link from Manual Setup.
2. On an iPhone install Scriptable. Copy the contents of iphone/IndiTV-Renew.js into a new script called IndiTV-Renew. Open it inside Scriptable, enter the link in the private prompt and choose Save & renew. Check LG's reported time and enable notifications.
3. In Apple Shortcuts add a Time of Day personal automation, repeat weekly and choose Run Immediately. Add the Scriptable Run Script action. Select IndiTV-Renew, set its parameter to weekly, and leave Run in App off. Run once to authorize it.
4. Open Developer Mode on the TV and check Remain Session. If the phone reports a problem or the TV timer gets low, press EXTEND before it reaches zero. If the LG session changes, choose Replace link in Scriptable. To stop, disable the automation and choose Forget link.

The script uses the community renewal method with direct HTTPS requests to LG. It stores the session token in Scriptable Keychain. LG may change those endpoints. The phone needs internet and must run the automation. This is a renewable developer install, with no guarantee of permanence. Scriptable tests are simulations, not a live session renewal.

[LG session rules](https://webostv.developer.lge.com/develop/getting-started/developer-mode-app) • [LG staff on the 1,000-hour cap](https://forum.webostv.developer.lge.com/t/whats-the-way-to-extend-dev-time-with-webos-cli/28033) • [Shortcuts](https://support.apple.com/guide/shortcuts/create-a-new-personal-automation-apdfbdbd7123/ios) • [Scriptable](https://apps.apple.com/us/app/scriptable/id1405459188)
