# Joya app (Android)

One app for every Joya: badges, bikes, strips and the big Joya. It works out
which one the phone is on and shows its controls. It also has two home screen
widgets. It needs no new firmware.

<a href="download/joya-app-story.mp4"><img src="story/app.jpg" width="270" alt="The app next to a lit Joya. Click for the video"></a>

**[Download the app](https://github.com/jbevedpm/warrolight/raw/joya-app/android/joya-app/download/joya-0.4.apk)** (version 0.4, Android 10 or later). Open the file on the phone and allow the install when Android asks.
Tested on a phone with a real badge; bikes and the big Joya so far only on an emulated Android 13.

| Joya | How it is found | How it is driven |
| --- | --- | --- |
| Badge | `GET /api/state` at the WiFi's gateway (192.168.4.1) | `/api/set` |
| Bike, strip | the same at 4.3.2.1; the answer has a `shape` | `/api/set` |
| Big Joya, 2D Joya on a computer | warrolight's WebSocket (port 8080) at the WiFi's DNS server, 192.168.0.100, joya.local, or a scan of the network | the same messages as the web remote |

- **WiFi:** "Buscar Joyas cerca" has Android list the networks called `Joya ...`
  and joins the one picked for this app only (`WifiNetworkSpecifier`), so there
  is no location permission and mobile data stays on. Android 10 or later.
- **One board at a time:** each board is its own WiFi. Boards with "Unirse al
  show" on pass changes to each other by ESP-NOW.
- **Widgets:** a tap opens an invisible activity (`QuickActivity`), because
  Android only lets an app on screen join a WiFi. Long press a widget to tie it
  to one Joya. If the phone is not on the Joya's WiFi, Android asks to connect;
  the app then stays on it for five minutes.

## Layout

- `app/src/main/java/org/joya/control/Joyas.kt`: the two protocols, no Android.
- `Hub.kt`: finding, joining and remembering Joyas. `Widgets.kt`, `QuickActivity.kt`: widgets.
- `download/`: the signed app, the video and the still. `story/`: what draws those two.
- `app/src/main/assets/`: the screen (HTML). `sims.js` is built by `build_sims.py`
  from the `sim.js` of the badge and the strip; run it after changing either.

## Build

    gradle assembleDebug testDebugUnitTest

Needs JDK 17+, Gradle 8.9+ and the Android SDK (platform 35). For a release
that updates the installed app, put `keystore.properties` (`storeFile`,
`storePassword`, `keyAlias`, `keyPassword`) next to this file; the key is not in git.

`python3 tools/fake_board.py bike 80 "Joya Bike 03"` stands in for a board. The
Android emulator finds it by itself.

`tools/page_test.js` presses every control of the page in Chrome (needs Playwright):
`node tools/page_test.js app/src/main/assets/index.html`.

On an emulator without KVM the WebView dies at start on V8's snapshot checksum. On a
userdebug image, turn that check off:
`adb shell 'echo "webview --js-flags=--no-verify-snapshot-checksum" > /data/local/tmp/webview-command-line'`
