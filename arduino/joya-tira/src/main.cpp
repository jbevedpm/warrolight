#include <Arduino.h>

#include "effects.h"  // defines USE_GET_MILLISECOND_TIMER before FastLED.h
//
#include <DNSServer.h>
#include <EEPROM.h>
#if defined(ARDUINO_ARCH_ESP32)
#include <ESPmDNS.h>
#include <WebServer.h>
#include <WiFi.h>
using RemoteServer = WebServer;
#ifndef WL_MAC_ADDR_LENGTH
#define WL_MAC_ADDR_LENGTH 6  // defined by the ESP8266 core only
#endif
#else
#include <ESP8266WebServer.h>
#include <ESP8266WiFi.h>
#include <ESP8266mDNS.h>
using RemoteServer = ESP8266WebServer;
#endif
#include <ESPNOWPixels.h>
#include <WifiEspNow.h>

#include "gradientPalettes.h"
#include "remote_page.h"

// Joya Tira: the Joya Badge firmware for ESP8266 boards (D1 mini style, data
// on D4) and ESP32 boards such as the ESP32-S3 mini (data on the GPIO set by
// JOYA_TIRA_DATA_PIN in platformio.ini), with a WS2812B strip of up to
// kMaxLeds LEDs. The LED count, the shape, the power limit and whether to join
// the show around are set from the remote and kept in EEPROM, so one build
// serves every board of a kind.
#if defined(JOYA_TIRA_DATA_PIN)
#define DATA_PIN JOYA_TIRA_DATA_PIN
#elif defined(ARDUINO_ARCH_ESP32)
#error "Set -DJOYA_TIRA_DATA_PIN=<GPIO> in platformio.ini for ESP32 boards"
#else
#define DATA_PIN D4
#endif
static constexpr uint8_t kDefaultBrightness = 64;
static constexpr uint16_t kDefaultMilliamps = 1500;
// Settings for a board that has never saved any (platformio.ini can change them).
#ifndef JOYA_TIRA_DEFAULT_SHAPE
#define JOYA_TIRA_DEFAULT_SHAPE kShapeJoya2D
#endif
#ifndef JOYA_TIRA_DEFAULT_LEDS
#define JOYA_TIRA_DEFAULT_LEDS kMaxLeds
#endif
static constexpr uint8_t kBroadcastAddress[]{0xff, 0xff, 0xff,
                                             0xff, 0xff, 0xff};
static const uint8_t kClient = random(6);
static constexpr int kChannel = 7;
static constexpr std::string_view kGatewayHostname = "joya-totems-gw";

#define PALETTE_CHANGE_INTERVAL 23
#define ANIMATION_CHANGE_INTERVAL 59

CRGB leds[kMaxLeds];
std::vector<CRGBPalette16> palettes = {
    gr65_hult_gp,                 //
    es_rivendell_15_gp,           //
    es_ocean_breeze_068_gp,       //
    Colorfull_gp,                 //
    Blue_Cyan_Yellow_gp,          //
    Coral_reef_gp,                //
    PartyColors_p,                //
    OceanColors_p,                //
    retro2_16_gp,                 //
    BlacK_Red_Magenta_Yellow_gp,  //
    es_emerald_dragon_08_gp,      //
    RainbowStripeColors_p,        //
    es_vintage_57_gp,             //
    departure_gp,                 //
    Analogous_1_gp,               //
    es_vintage_01_gp,             //
    lava_gp,                      //
    RainbowColors_p,              //
    fire_gp,                      //
    es_ocean_breeze_036_gp,       //
    ib_jul01_gp,                  //
    GMT_drywet_gp,                //
    BlacK_Magenta_Red_gp,         //
    Magenta_Evening_gp,           //
    rgi_15_gp,                    //
    rainbowsherbet_gp,            //
    LavaColors_p,                 //
    Sunset_Real_gp,               //
    ib15_gp,                      //
    es_landscape_33_gp,           //
    ForestColors_p,               //
    HeatColors_p,                 //
    es_autumn_19_gp,              //
    es_pinksplash_08_gp,          //
    Pink_Purple_gp,               //
    Fuschia_7_gp,                 //
    es_pinksplash_07_gp,          //
    BlacK_Blue_Magenta_White_gp,  //
    gr64_hult_gp,                 //
};
CRGBPalette16 currentPalette = palettes[0];

// ---------------------------------------------------------------------------
// Clocks. synced_ms() is the clock the badges agree on over ESP-NOW (MILLIS
// messages, unchanged from JoyaBikes). get_millisecond_timer() is what the
// animations see: the synced clock scaled by the remote's speed setting, and
// continuous across speed changes, so every badge computes the same frame.
// ---------------------------------------------------------------------------
static long millis_offset = 0;
static uint32_t synced_ms() { return millis() + millis_offset; }

struct State {
  uint8_t effect = 0;
  uint8_t pal = 0;
  uint8_t bri = kDefaultBrightness;
  uint16_t speed100 = 100;  // 25..300, percent
  bool autoCycle = true;
  bool power = true;
  bool badgeMap = true;  // true: 2D versions, false: strip versions (STATE msg)
  uint32_t stampMs = 0;  // synced_ms() when this state was set
  uint32_t stampVt = 0;  // animation time at that moment
};
static State state;

uint32_t get_millisecond_timer() {
  const uint32_t now = synced_ms();
  const uint32_t d = now > state.stampMs ? now - state.stampMs : 0;
  return state.stampVt + static_cast<uint32_t>((static_cast<uint64_t>(d) * state.speed100) / 100);
}

static uint8_t effectiveEffect() {
  if (!state.autoCycle) return state.effect;
  return (get_millisecond_timer() / 1000 / ANIMATION_CHANGE_INTERVAL) % kNumEffects;
}
static uint8_t effectivePalette() {
  if (!state.autoCycle) return state.pal;
  return (get_millisecond_timer() / 1000 / PALETTE_CHANGE_INTERVAL) % palettes.size();
}

static void applyState() { FastLED.setBrightness(state.bri); }
static bool joinShow();
static void sendState(int times);
static void printState(const char* why) {
  Serial.printf("State (%s): effect=%u pal=%u bri=%u speed=%u%% auto=%d power=%d map=%s\n",
                why, effectiveEffect(), effectivePalette(), state.bri, state.speed100,
                state.autoCycle, state.power, state.badgeMap ? "badge" : "strip");
}
// Every change to `state` goes: snapshot the clocks, edit, commit. The
// snapshot must come first because the animation clock depends on the speed
// being edited; stamping it keeps the animation continuous.
struct Clocks {
  uint32_t vt, now;
};
static Clocks clocksNow() { return {get_millisecond_timer(), synced_ms()}; }
static void commitState(Clocks before, const char* why) {
  state.stampVt = before.vt;
  state.stampMs = before.now;
  applyState();
  sendState(3);
  printState(why);
}

// ---------------------------------------------------------------------------
// ESP-NOW: MILLIS clock sync (as before), STATE sync (new), gateway pixels.
// ---------------------------------------------------------------------------
static constexpr std::string_view kMillisHeader = "MILLIS";
static constexpr size_t kMillisMsgLen =
    /*kMillisHeader.size()=*/6 + WL_MAC_ADDR_LENGTH + sizeof(unsigned long);
static uint8_t my_mac[WL_MAC_ADDR_LENGTH];
static uint8_t millis_mac[WL_MAC_ADDR_LENGTH];

struct __attribute__((packed)) StateMsg {
  char header[5];  // "STATE"
  uint8_t version;
  uint8_t effect, pal, bri;
  uint16_t speed100;
  uint8_t flags;  // bit0 auto, bit1 power, bit2 badge map
  uint32_t stampMs, stampVt;
};
static constexpr uint8_t kStateVersion = 1;

static void sendState(int times) {
  if (!joinShow()) return;
  StateMsg m;
  memcpy(m.header, "STATE", 5);
  m.version = kStateVersion;
  m.effect = state.effect;
  m.pal = state.pal;
  m.bri = state.bri;
  m.speed100 = state.speed100;
  m.flags = (state.autoCycle ? 1 : 0) | (state.power ? 2 : 0) | (state.badgeMap ? 4 : 0);
  m.stampMs = state.stampMs;
  m.stampVt = state.stampVt;
  for (int i = 0; i < times; ++i) {
    WifiEspNow.send(kBroadcastAddress, reinterpret_cast<const uint8_t*>(&m), sizeof m);
  }
}

static bool maybeHandleStateMsg(const uint8_t* buf, size_t count) {
  if (count != sizeof(StateMsg)) return false;
  StateMsg m;
  memcpy(&m, buf, sizeof m);
  if (memcmp(m.header, "STATE", 5) != 0) return false;
  if (m.version != kStateVersion) return true;
  if (!joinShow()) return true;  // on its own: other boards do not drive it
  if (m.stampMs <= state.stampMs) return true;  // ours is as new or newer
  const uint32_t now = synced_ms();
  if (m.stampMs > now) millis_offset += m.stampMs - now;  // their clock is ahead
  state.effect = m.effect < kNumEffects ? m.effect : 0;
  state.pal = m.pal < palettes.size() ? m.pal : 0;
  state.bri = m.bri ? m.bri : 1;
  state.speed100 = constrain(m.speed100, 25, 300);
  state.autoCycle = m.flags & 1;
  state.power = m.flags & 2;
  state.badgeMap = m.flags & 4;
  state.stampMs = m.stampMs;
  state.stampVt = m.stampVt;
  applyState();
  printState("from the show");
  return true;
}

std::optional<unsigned long> last_frame_millis;
std::unique_ptr<std::vector<CRGB>> latest_frame = nullptr;

bool handleNewFrame(const CRGB* pixels, size_t length) {
  last_frame_millis = millis();
  auto new_frame = std::make_unique<std::vector<CRGB>>(pixels, pixels + length);
  latest_frame = std::move(new_frame);
  return true;
}

ESPNOWReceiver espNowReceiver(kGatewayHostname, kMaxLeds, kClient,
                              handleNewFrame);

bool maybeHandleMillisMsg(const uint8_t* buf, size_t count) {
  if (count != kMillisMsgLen) return false;
  std::string_view header(
      static_cast<const char*>(static_cast<const void*>(buf)),
      kMillisHeader.length());
  if (header != kMillisHeader) return false;
  const uint8_t* mac = buf + kMillisHeader.length();
  const bool same_mac = std::equal(mac, mac + WL_MAC_ADDR_LENGTH, my_mac);
  const uint8_t* msg_millis_bytes = mac + WL_MAC_ADDR_LENGTH;
  unsigned long msg_millis;
  memcpy(&msg_millis, msg_millis_bytes, sizeof(unsigned long));

  unsigned long current_millis = synced_ms();
  if (msg_millis > current_millis) {
    const unsigned long diff = msg_millis - current_millis;
    if (!same_mac || diff > 1000) {
      millis_offset += diff;
      std::copy(mac, mac + WL_MAC_ADDR_LENGTH, millis_mac);
    }
  }
  return true;
}

void handleMessage(const uint8_t mac[WIFIESPNOW_ALEN], const uint8_t* buf,
                   size_t count, void* arg) {
  if (maybeHandleMillisMsg(buf, count)) return;
  if (maybeHandleStateMsg(buf, count)) return;
  espNowReceiver.handlePacket(mac, buf, count);
}

static void sendMillisMsg() {
  auto current_millis = synced_ms();
  uint8_t millis_msg[kMillisMsgLen];
  size_t offset = 0;
  std::copy(kMillisHeader.data(), kMillisHeader.data() + kMillisHeader.size(),
            millis_msg + offset);
  offset += kMillisHeader.size();
  std::copy(millis_mac, millis_mac + WL_MAC_ADDR_LENGTH, millis_msg + offset);
  offset += WL_MAC_ADDR_LENGTH;
  uint8_t* current_millis_bytes =
      static_cast<uint8_t*>(static_cast<void*>(&current_millis));
  std::copy(current_millis_bytes,
            current_millis_bytes + sizeof(decltype(current_millis)),
            millis_msg + offset);
  for (size_t i = 0; i < 3; ++i) {
    WifiEspNow.send(kBroadcastAddress, millis_msg, kMillisMsgLen);
  }
}

// ---------------------------------------------------------------------------
// Web remote on the board's own WiFi. The wildcard DNS sends the phone's
// connectivity check to the remote, so it opens by itself on connecting. By
// hand: http://4.3.2.1/ or http://joya.local/ (mDNS for iPhone and Mac, the
// wildcard DNS for Android). The address is outside the private ranges on
// purpose: some Android phones do not open a portal that resolves to one.
// Every board uses the same address, each on its own WiFi.
// ---------------------------------------------------------------------------
static RemoteServer server(80);
static DNSServer dns;
static const IPAddress kApIp(4, 3, 2, 1);
static constexpr const char* kHostname = "joya";
static String ssid;  // the badge's name, also its WiFi name

// The settings live in the EEPROM sector so they survive reboots and
// reflashes. A badge's sector ("JOYA") is not read: a tira starts fresh.
struct Settings {
  uint32_t magic;
  char name[24];
  uint16_t numLeds;
  uint8_t shape;
  uint8_t join;  // 1: follow and lead the boards around, 0: on its own
  uint16_t milliamps;
};
static constexpr uint32_t kSettingsMagic = 0x4A4F5954;  // "JOYT"
static constexpr size_t kNameMax = 20;
static Settings settings = {kSettingsMagic, {}, JOYA_TIRA_DEFAULT_LEDS, JOYA_TIRA_DEFAULT_SHAPE, 1,
                            kDefaultMilliamps};
static uint32_t apRenameAt = 0;  // millis() at which to apply a new name

static bool joinShow() { return settings.join != 0; }

static bool validName(const String& s) {
  if (s.length() < 1 || s.length() > kNameMax) return false;
  for (char c : s) {
    if (c < 0x20 || c > 0x7e || c == '"' || c == '\\') return false;
  }
  return true;
}

static void loadSettings() {
  Settings s;
  EEPROM.begin(sizeof(Settings));
  EEPROM.get(0, s);
  if (s.magic != kSettingsMagic) return;  // keep the defaults
  s.name[sizeof(s.name) - 1] = 0;
  if (!validName(String(s.name))) s.name[0] = 0;
  s.numLeds = constrain(s.numLeds, 1, kMaxLeds);
  if (s.shape >= kNumShapes) s.shape = kShapeStrip;
  s.join = s.join ? 1 : 0;
  s.milliamps = constrain(s.milliamps, 100, 10000);
  settings = s;
}

static void saveSettings() {
  settings.magic = kSettingsMagic;
  EEPROM.put(0, settings);
  EEPROM.commit();
}

// Saves the board's name, which is also its WiFi name. The WiFi restarts with
// it a moment later, after the reply to the remote has gone out.
static bool setName(String name) {
  name.trim();
  if (!validName(name)) return false;
  if (name == settings.name) return true;
  memset(settings.name, 0, sizeof settings.name);
  strncpy(settings.name, name.c_str(), sizeof(settings.name) - 1);
  saveSettings();
  if (name != ssid) apRenameAt = millis() + 500;
  ssid = name;
  Serial.printf("Name saved: \"%s\" (WiFi restarts with it)\n", ssid.c_str());
  return true;
}

// "name=Joya Bike 01" and a newline over USB names the board, so a batch can
// be numbered while flashing (see provision.py).
static void readSerialCommand() {
  static String line;
  while (Serial.available()) {
    const char c = Serial.read();
    if (c != '\n' && c != '\r') {
      if (line.length() < 64) line += c;
      continue;
    }
    if (line.startsWith("name=")) {
      Serial.printf("Name %s: \"%s\"\n", setName(line.substring(5)) ? "is" : "rejected",
                    ssid.c_str());
    }
    line = "";
  }
}

static void applyLayout() {
  effectsInit(static_cast<Shape>(settings.shape), settings.numLeds);
  FastLED.setMaxPowerInVoltsAndMilliamps(5, settings.milliamps);
  FastLED.show();  // blanks LEDs past the new count
}

static void sendStateJson() {
  char buf[260];
  snprintf(buf, sizeof buf,
           "{\"name\":\"%s\",\"effect\":%u,\"pal\":%u,\"bri\":%u,\"speed\":%u,"
           "\"auto\":%d,\"power\":%d,\"map\":%d,\"leds\":%u,\"shape\":%u,"
           "\"join\":%u,\"ma\":%u,\"max\":%u}",
           ssid.c_str(), effectiveEffect(), effectivePalette(), state.bri,
           state.speed100, state.autoCycle, state.power, state.badgeMap,
           settings.numLeds, settings.shape, settings.join, settings.milliamps,
           kMaxLeds);
  server.send(200, "application/json", buf);
}

static void handleSet() {
  const Clocks before = clocksNow();
  const uint8_t curEffect = effectiveEffect();
  const uint8_t curPal = effectivePalette();
  bool changed = false;
  if (server.hasArg("effect")) {
    const long e = server.arg("effect").toInt();
    if (e >= 0 && e < kNumEffects) {
      if (state.autoCycle) state.pal = curPal;  // freeze the palette too
      state.effect = e;
      state.autoCycle = false;
      changed = true;
    }
  }
  if (server.hasArg("pal")) {
    const long p = server.arg("pal").toInt();
    if (p >= 0 && p < static_cast<long>(palettes.size())) {
      if (state.autoCycle) state.effect = curEffect;
      state.pal = p;
      state.autoCycle = false;
      changed = true;
    }
  }
  if (server.hasArg("bri")) {
    state.bri = constrain(server.arg("bri").toInt(), 1, 255);
    changed = true;
  }
  if (server.hasArg("speed")) {
    state.speed100 = constrain(server.arg("speed").toInt(), 25, 300);
    changed = true;
  }
  if (server.hasArg("auto")) {
    state.autoCycle = server.arg("auto").toInt() != 0;
    changed = true;
  }
  if (server.hasArg("power")) {
    state.power = server.arg("power").toInt() != 0;
    changed = true;
  }
  if (server.hasArg("map")) {
    state.badgeMap = server.arg("map").toInt() != 0;
    changed = true;
  }
  bool layout = false;
  if (server.hasArg("leds")) {
    const long n = server.arg("leds").toInt();
    if (n >= 1 && n <= kMaxLeds && n != settings.numLeds) {
      settings.numLeds = n;
      layout = true;
    }
  }
  if (server.hasArg("shape")) {
    const long sh = server.arg("shape").toInt();
    if (sh >= 0 && sh < kNumShapes && sh != settings.shape) {
      settings.shape = sh;
      layout = true;
    }
  }
  if (server.hasArg("ma")) {
    const long ma = server.arg("ma").toInt();
    if (ma >= 100 && ma <= 10000 && ma != settings.milliamps) {
      settings.milliamps = ma;
      layout = true;
    }
  }
  if (server.hasArg("join")) {
    const uint8_t j = server.arg("join").toInt() != 0;
    if (j != settings.join) {
      settings.join = j;
      saveSettings();
      Serial.printf("Join the show: %s\n", j ? "yes" : "no");
      if (j) sendState(3);  // bring this board's look to the others
    }
  }
  if (layout) {
    saveSettings();
    applyLayout();
    Serial.printf("Layout: %u LEDs, shape %u, %u mA\n", settings.numLeds, settings.shape,
                  settings.milliamps);
  }
  if (server.hasArg("name")) {
    setName(server.arg("name"));
  }
  if (changed) commitState(before, "remote");
  sendStateJson();
}

static void handleNotFound() {
  // Captive portal: any other host (the phone's connectivity check) lands on
  // the remote.
  if (server.hostHeader() != kApIp.toString()) {
    server.sendHeader("Location", String("http://") + kApIp.toString() + "/", true);
    server.sendHeader("Cache-Control", "no-store");
    server.send(302, "text/plain", "");
    return;
  }
  server.send(404, "text/plain", "not found");
}

static void setupRemote() {
  WiFi.softAPConfig(kApIp, kApIp, IPAddress(255, 255, 255, 0));
  WiFi.softAP(ssid.c_str(), nullptr, kChannel, false, 4);
  dns.setErrorReplyCode(DNSReplyCode::NoError);
  dns.start(53, "*", kApIp);
  server.on("/", HTTP_GET, [] {
    server.sendHeader("Content-Encoding", "gzip");
    server.send_P(200, PSTR("text/html"), reinterpret_cast<PGM_P>(kRemotePageGz),
                  kRemotePageGzLen);
  });
  server.on("/api/state", HTTP_GET, sendStateJson);
  server.on("/api/set", handleSet);
  server.onNotFound(handleNotFound);
  server.begin();
#if defined(ARDUINO_ARCH_ESP32)
  if (MDNS.begin(kHostname)) MDNS.addService("http", "tcp", 80);
#else
  if (MDNS.begin(kHostname, kApIp)) MDNS.addService("http", "tcp", 80);
#endif
}

// ---------------------------------------------------------------------------
void setup() {
  Serial.begin(115200);
  Serial.println("\nJoya Tira (JoyaBikes 2023 effects) + remote");
  Serial.print("Client id: ");
  Serial.println(kClient);
  loadSettings();
  // The controller always drives kMaxLeds; LEDs past the count stay black.
  FastLED.addLeds<WS2812B, DATA_PIN, GRB>(leds, kMaxLeds);
  FastLED.setBrightness(state.bri);
  FastLED.setDither(DISABLE_DITHER);
  applyLayout();
  Serial.printf("Layout: %u LEDs, shape %u, %u mA, join %u\n", settings.numLeds,
                settings.shape, settings.milliamps, settings.join);

  WiFi.persistent(false);
  WiFi.mode(WIFI_AP_STA);
#if !defined(ARDUINO_ARCH_ESP32)
  WiFi.setAutoConnect(false);
#endif
  WiFi.setAutoReconnect(false);
  WiFi.macAddress(my_mac);
  WiFi.macAddress(millis_mac);
  ssid = settings.name;
  if (!ssid.length()) {
    char tail[6];
    snprintf(tail, sizeof tail, "%02X%02X", my_mac[4], my_mac[5]);
    ssid = String("Joya Tira ") + tail;
  }
  setupRemote();  // the soft AP pins the radio to kChannel

  Serial.print("MAC address of this node is ");
  Serial.println(WiFi.macAddress());
  Serial.print("WiFi channel is ");
  Serial.println(WiFi.channel());
  Serial.print("Remote: join \"");
  Serial.print(ssid);
  Serial.println("\" and open http://4.3.2.1/ (or http://joya.local/)");

  WifiEspNow.onReceive(handleMessage, nullptr);
  WifiEspNow.begin();
  WifiEspNow.addPeer(kBroadcastAddress);
  printState("boot");
}

static void updatePalette() {
  auto& targetPalette = palettes[effectivePalette()];
  nblendPaletteTowardPalette(currentPalette, targetPalette, 12);
}

void loop() {
  readSerialCommand();
  dns.processNextRequest();
  server.handleClient();
#if !defined(ARDUINO_ARCH_ESP32)
  MDNS.update();
#endif
  if (apRenameAt && static_cast<int32_t>(millis() - apRenameAt) >= 0) {
    apRenameAt = 0;
    WiFi.softAP(ssid.c_str(), nullptr, kChannel, false, 4);
    Serial.print("WiFi name is now ");
    Serial.println(ssid);
  }

  // Frames streamed by the gateway win while they keep coming.
  auto frame = std::move(latest_frame);
  if (frame && state.power) {
    std::copy(frame->begin(), std::min(frame->end(), frame->begin() + gNumLeds),
              leds);
    uint8_t dothue = 0;
    for (int i = 0; i < 4; i++) {
      leds[beatsin16(1 + 1 * i, 0, gNumLeds - 1)] |= CHSV(dothue, 128, 64);
      dothue += 64;
    }
    FastLED.show();
  }
  const bool streaming = last_frame_millis && millis() - *last_frame_millis <= 10000;

  // Own animation: one tick per 17 ms of animation time, so the speed setting
  // scales everything (fades, ripples, beats) the same way on every badge.
  static uint32_t lastVt = 0;
  static bool vtInit = false;
  const uint32_t vt = get_millisecond_timer();
  if (!vtInit) {
    lastVt = vt;
    vtInit = true;
  }
  const uint32_t dv = vt - lastVt;
  if (!streaming && dv >= 17) {
    uint32_t ticks = dv / 17;
    if (ticks > 4) {  // fell behind, or the clock jumped: resync
      ticks = 4;
      lastVt = vt;
    } else {
      lastVt += ticks * 17;
    }
    if (state.power) {
      const uint8_t effect = effectiveEffect();
      for (uint32_t t = 0; t < ticks; t++) {
        updatePalette();
        drawEffect(effect, state.badgeMap && settings.shape != kShapeStrip);
      }
    } else {
      FastLED.clear();
    }
    FastLED.show();
  }

  static uint32_t tMillis = 0, tState = 0;
  const uint32_t now = millis();
  if (now - tMillis >= 1000) {
    tMillis = now;
    sendMillisMsg();
    Serial.print("Current millis: ");
    Serial.println(synced_ms());
  }
  if (now - tState >= 3000) {  // late joiners and rebooted badges catch up
    tState = now;
    sendState(1);
  }
}
