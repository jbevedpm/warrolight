# Joya Tira

The Joya Badge firmware (`../joya-badge`) for plain ESP8266 boards (D1 mini
style, 4MB flash, CH340 USB) driving a WS2812B strip of up to 300 LEDs on D4.
One build serves every board: the strip is configured from the web remote and
kept in EEPROM.

What is different from `joya-badge`:

- **Shape and LED count from the remote.** "Joya 2D" lays the LEDs around the
  minijoya2d gem (`server/setups/geometries/minijoya2d.js`): LED 0 at the bottom
  left corner, then the base (70 of 300), the right short side (32), the right
  long side up to the apex (83), the left long side (83) and the left short side
  (32). Other counts keep those proportions (150 gives 35, 16, 42, 41, 16).
  "Tira suelta" is a straight strip. The 2D versions of the effects use these
  positions inside the badge's millimetre box, so dot, ring and fire sizes stay
  as tuned on the badge.
- **Join the show (on by default).** When on, the board follows and leads every
  tira and badge in range that also has it on, over ESP-NOW (same STATE message
  as the badges). When off, it ignores them and only obeys its own remote.
- **Power limit** in mA from the remote (default 1500), for FastLED's limiter.
- No MODE button and no battery sense. Serial at 115200.
- WiFi name `Joya Tira XXXX` until renamed; remote at http://joya.local/ or
  http://192.168.4.1/.

Clock sync with the `joya-totems-gw` gateway and streamed pixel frames work as in
`joya-badge`.

The remote page is `remote/page.html` + `remote/sim.js`. After editing them run
`python3 remote/build_page.py`, which writes `src/remote_page.h`.

## Build and flash

```
pio run
pio run -t upload --upload-port /dev/cu.usbserial-XXX                 # starts as Joya 2D
pio run -e tira-suelta -t upload --upload-port /dev/cu.usbserial-XXX  # starts as a loose strip
```

The starting shape only applies to a board that has never saved settings;
after that the remote decides.

Back up the board first:

```
esptool --port /dev/cu.usbserial-XXX --baud 115200 read-flash 0 ALL backup.bin
```
