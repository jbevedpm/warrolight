# Joya Tira

The Joya Badge firmware (`../joya-badge`) driving a WS2812B strip of up to 300
LEDs from:

- **ESP32-S3 SuperMini** (or any ESP32-S3FH4R2 mini board, 4MB flash, native
  USB): data on **GPIO13**, through a 330 Ω resistor, no level shifter. Env
  `tira-s3`. GPIO13 sits on the same edge as 5V and GND, so the three strip
  wires leave together. Another pin: change `JOYA_TIRA_DATA_PIN` in
  `platformio.ini` (avoid 0, 3, 45, 46, 19, 20, 26-37 and 48).
- **ESP8266** boards (D1 mini style, 4MB flash, CH340 USB): data on D4. Env
  `tira`.

One build serves every board of a kind: the strip is configured from the web
remote and kept in EEPROM (flash on the ESP32). ESP8266 and ESP32-S3 boards
join the same show over ESP-NOW.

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
- No MODE button and no battery sense. Serial at 115200 (over the native USB
  on the S3).
- WiFi name `Joya Tira XXXX` until renamed; the remote opens by itself
  on connecting (captive portal). By hand: http://4.3.2.1/ or
  http://joya.local/.

Clock sync with the `joya-totems-gw` gateway and streamed pixel frames work as in
`joya-badge`.

The remote page is `remote/page.html` + `remote/sim.js`. After editing them run
`python3 remote/build_page.py`, which writes `src/remote_page.h`.

## Build and flash

ESP32-S3 SuperMini (USB-C straight to the Mac; unplug the powerbank first):

```
pio run -e tira-s3 -t upload --upload-port /dev/cu.usbmodemXXX         # starts as Joya 2D
pio run -e tira-s3-suelta -t upload --upload-port /dev/cu.usbmodemXXX  # starts as a loose strip
```

If the port does not show up or the upload fails, hold BOOT, tap RESET,
release BOOT, and upload again. After the first flash press RESET once.

Without PlatformIO, a prebuilt image for the S3 can go in at offset 0 with
`esptool --chip esp32s3 --port /dev/cu.usbmodemXXX write-flash 0x0 joya-tira-s3-merged.bin`
or from https://espressif.github.io/esptool-js/ in Chrome.

To number a batch, `provision.py` flashes the S3 on the USB, names it
`Joya Bike NN` with the next free number and records number and MAC in a CSV. A
board already in the CSV keeps its number, and only its app is updated, so its
saved settings stay. Any board also takes `name=Joya Bike 01` and a newline over
serial.

ESP8266:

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
