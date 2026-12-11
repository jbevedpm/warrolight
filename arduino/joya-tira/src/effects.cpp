// The twelve JoyaBikes 2023 animations from joya-badge, each in two versions:
//  - strip: the original, which runs along the chain of LEDs
//  - 2D: the same animation driven by each LED's x, y in the chosen shape
// Time comes from get_millisecond_timer() (the synced, speed scaled clock),
// so every tira and badge in range shows the same thing at the same moment.
//
// Positions live in the badge's millimetre box (x 10.5..64.5, y 8..48, y grows
// downwards) so the sizes tuned on the badge (dot width, ring width, fire
// height) keep working on any shape and any LED count.

#include "effects.h"

#include <math.h>

const char* const kEffectNames[kNumEffects] = {
    "Chase", "Ripples", "Plasma", "Noise", "Sinelon", "Serendipity",
    "Sweep", "Bars",    "Fire",   "Blur",  "Juggle",  "Confetti"};

uint16_t gNumLeds = kMaxLeds;
static Shape gShape = kShapeJoya2D;

static float kLedX[kMaxLeds], kLedY[kMaxLeds];
// Normalised -1..1 over the LED box.
static float NX[kMaxLeds], NY[kMaxLeds];
static constexpr float kCX = 37.5f, kCY = 28.0f;

// minijoya2d (server/setups/geometries/minijoya2d.js): one strip around a
// five sided gem, apex up. LED 0 is at the bottom left corner; the chain runs
// along the base (70 of 300), up the right short side (32), the right long
// side to the apex (83), down the left long side (83) and the left short side
// (32). Other counts keep the same proportions.
static constexpr float kGemPts[6][2] = {
    {-0.57f, 0.0f}, {0.57f, 0.0f}, {0.97f, -0.34f}, {0.0f, -1.36f}, {-0.97f, -0.34f}, {-0.57f, 0.0f}};
static constexpr float kGemCum[6] = {0, 70, 102, 185, 268, 300};
static constexpr float kGemScale = 54.0f / 1.94f;
// The gem in mm, closed (first point repeated).
static float gemX[6], gemY[6];

static constexpr float kTwoPi = 6.28318530718f;

void effectsInit(Shape shape, uint16_t numLeds) {
  gShape = shape < kNumShapes ? shape : kShapeStrip;
  gNumLeds = constrain(numLeds, 1, kMaxLeds);
  for (int k = 0; k < 6; k++) {
    gemX[k] = kCX + kGemPts[k][0] * kGemScale;
    gemY[k] = kCY + (kGemPts[k][1] + 0.68f) * kGemScale;
  }
  for (int i = 0; i < gNumLeds; i++) {
    const float u = (i + 0.5f) / gNumLeds;
    if (gShape == kShapeJoya2D) {
      const float c = u * 300.0f;
      int s = 0;
      while (s < 4 && c >= kGemCum[s + 1]) s++;
      const float t = (c - kGemCum[s]) / (kGemCum[s + 1] - kGemCum[s]);
      kLedX[i] = gemX[s] + (gemX[s + 1] - gemX[s]) * t;
      kLedY[i] = gemY[s] + (gemY[s + 1] - gemY[s]) * t;
    } else {
      kLedX[i] = 10.5f + 54.0f * u;
      kLedY[i] = kCY;
    }
    NX[i] = (kLedX[i] - kCX) / 27.0f;
    NY[i] = (kLedY[i] - kCY) / 20.0f;
  }
  fill_solid(leds, kMaxLeds, CRGB::Black);
}

// ---------------------------------------------------------------------------
// 2D helpers
// ---------------------------------------------------------------------------
// Smooth 0..1 oscillator with the same period as beatsin16(bpm), no quantising.
static float beatf(uint32_t ms, uint16_t bpm, float phase = 0) {
  const uint32_t period = 60000UL / bpm;
  const float u = (ms % period) / static_cast<float>(period);
  return sinf(u * kTwoPi + phase) * 0.5f + 0.5f;
}

// A point along the chain, t in 0..10 for one lap (the badge had 10 rim LEDs).
static void rimPoint(float t, float& x, float& y) {
  t = fmodf(t, 10.0f);
  if (t < 0) t += 10.0f;
  const float p = t / 10.0f * gNumLeds;
  const int i = static_cast<int>(p) % gNumLeds;
  const int j = (i + 1) % gNumLeds;
  const float f = p - static_cast<int>(p);
  x = kLedX[i] + (kLedX[j] - kLedX[i]) * f;
  y = kLedY[i] + (kLedY[j] - kLedY[i]) * f;
}

// Unit square -> a point inside the shape, a few mm in from its edge.
static void inBoard(float sx, float sy, float& x, float& y) {
  if (gShape != kShapeJoya2D) {
    x = 10.5f + 54.0f * sx;
    y = kCY;
    return;
  }
  constexpr float m = 3.0f;
  const float top = gemY[3], bottom = gemY[0];
  y = top + m + (bottom - top - 2 * m) * sy;
  float lo = 1e9f, hi = -1e9f;
  for (int k = 0; k < 5; k++) {
    const float y0 = gemY[k], y1 = gemY[k + 1];
    if ((y < y0) == (y < y1) || y0 == y1) continue;
    const float xc = gemX[k] + (gemX[k + 1] - gemX[k]) * (y - y0) / (y1 - y0);
    lo = min(lo, xc);
    hi = max(hi, xc);
  }
  if (lo > hi) {
    x = kCX;
    return;
  }
  const float w = hi - lo - 2 * m;
  x = w > 0 ? lo + m + w * sx : (lo + hi) / 2;
}

static uint16_t nearest(float x, float y) {
  uint16_t best = 0;
  float bestD = 1e9f;
  for (int i = 0; i < gNumLeds; i++) {
    const float dx = x - kLedX[i], dy = y - kLedY[i];
    const float d = dx * dx + dy * dy;
    if (d < bestD) {
      bestD = d;
      best = i;
    }
  }
  return best;
}

static CRGB scaled(const CRGB& c, float w) {
  return CRGB(static_cast<uint8_t>(c.r * w + 0.5f),
              static_cast<uint8_t>(c.g * w + 0.5f),
              static_cast<uint8_t>(c.b * w + 0.5f));
}

// A point of light at x, y (mm); each LED takes what lands within ~sigma of it.
// add=true adds (saturating), add=false keeps the max per channel.
// The ESP8266 has no FPU: LEDs out of reach are skipped before any expf().
static void splat(float x, float y, const CRGB& c, float sigma, bool add) {
  const float s2 = 2.0f * sigma * sigma;
  const float reach = 2.65f * sigma;  // exp(-r^2/s2) < 0.03 past this
  for (int i = 0; i < gNumLeds; i++) {
    const float dx = x - kLedX[i];
    if (dx > reach || dx < -reach) continue;
    const float dy = y - kLedY[i];
    if (dy > reach || dy < -reach) continue;
    const float w = expf(-(dx * dx + dy * dy) / s2);
    if (w < 0.03f) continue;
    const CRGB d = scaled(c, w);
    if (add) {
      leds[i] += d;
    } else {
      leds[i] |= d;
    }
  }
}

// Every shape is one chain, so light spreads to the LEDs next to it.
static void blur2d(uint8_t amt) { blur1d(leds, gNumLeds, amt); }

#define qsubd(x, b) ((x > b) ? b : 0)
#define qsuba(x, b) ((x > b) ? x - b : 0)

// ---------------------------------------------------------------------------
// 1. Chase (sinechase)
// ---------------------------------------------------------------------------
static void sinechase_strip() {
  fadeToBlackBy(leds, gNumLeds, 40);
  uint8_t dothue = 0;
  for (int i = 0; i < 8; i++) {
    leds[(i * gNumLeds / 8 + beatsin16(1 + i, 0, 2 * gNumLeds)) % gNumLeds] |=
        CHSV(dothue, 200, 255);
    dothue += 32;
  }
}

// Eight hue dots run around the rim, each at its own tempo.
static void sinechase_badge() {
  const uint32_t ms = get_millisecond_timer();
  fadeToBlackBy(leds, gNumLeds, 40);
  uint8_t dothue = 0;
  for (int i = 0; i < 8; i++) {
    const float t = i * 10.0f / 8.0f + beatf(ms, 1 + i) * 20.0f;
    float x, y;
    rimPoint(t, x, y);
    splat(x, y, CRGB(CHSV(dothue, 200, 255)), 6.0f, /*add=*/false);
    dothue += 32;
  }
}

// ---------------------------------------------------------------------------
// 2. Ripples (rippless)
// ---------------------------------------------------------------------------
static void rippless_strip() {
#define maxRipples 10
  struct Ripple {
    uint8_t brightness;
    int8_t color;
    int16_t pos;
    int8_t velocity;
    uint8_t life;
    uint8_t maxLife;
    uint8_t fade;
    bool exist;

    void Move() {
      pos += velocity;
      life++;
      if (pos > gNumLeds - 1) {
        velocity *= -1;
        pos = gNumLeds - 1;
      }
      if (pos < 0) {
        velocity *= -1;
        pos = 0;
      }
      brightness = scale8(brightness, fade);
      if (life > maxLife) exist = false;
    }
    void Init(uint8_t Fade, uint8_t MaxLife) {
      pos = random16(gNumLeds / 8, gNumLeds - gNumLeds / 8);
      velocity = 1;
      life = 0;
      maxLife = MaxLife;
      exist = true;
      brightness = 255;
      color = get_millisecond_timer();
      fade = Fade;
    }
  };
  static Ripple ripples[maxRipples];
  for (int i = 0; i < maxRipples; i += 2) {
    if (random8() > 224 && !ripples[i].exist) {
      ripples[i].Init(192, 10);
      ripples[i + 1] = ripples[i];
      ripples[i + 1].velocity *= -1;
    }
  }
  for (int i = 0; i < maxRipples; i++) {
    if (ripples[i].exist) {
      leds[ripples[i].pos] = ColorFromPalette(
          currentPalette, ripples[i].color, ripples[i].brightness, LINEARBLEND);
      ripples[i].Move();
    }
  }
  fadeToBlackBy(leds, gNumLeds, 160);
}

// A ripple starts at a random LED and grows as a ring across the lattice.
static void rippless_badge() {
  struct Ring {
    float x, y;
    uint8_t life, bri, color;
    bool exist;
  };
  static Ring rings[5] = {};
  const uint32_t ms = get_millisecond_timer();
  for (auto& r : rings) {
    if (random8() > 232 && !r.exist) {
      const uint16_t at = random16(gNumLeds);
      r.x = kLedX[at];
      r.y = kLedY[at];
      r.life = 0;
      r.exist = true;
      r.bri = 255;
      r.color = ms;
    }
  }
  for (auto& r : rings) {
    if (!r.exist) continue;
    const float rad = r.life * 3.2f;
    const CRGB c = ColorFromPalette(currentPalette, r.color, r.bri, LINEARBLEND);
    const float inner = rad > 5.0f ? (rad - 5.0f) * (rad - 5.0f) : 0.0f;
    const float outer = (rad + 5.0f) * (rad + 5.0f);
    for (int i = 0; i < gNumLeds; i++) {
      const float dx = r.x - kLedX[i], dy = r.y - kLedY[i];
      const float d2 = dx * dx + dy * dy;
      if (d2 >= outer || d2 <= inner) continue;
      const float w = 1.0f - fabsf(sqrtf(d2) - rad) / 5.0f;
      if (w > 0) leds[i] |= scaled(c, w);
    }
    r.life++;
    r.bri = scale8(r.bri, 200);
    if (r.life > 12) r.exist = false;
  }
  fadeToBlackBy(leds, gNumLeds, 120);
}

// ---------------------------------------------------------------------------
// 3. Plasma
// ---------------------------------------------------------------------------
static void plasma_strip() {
  int thisPhase = beatsin8(6, -64, 64);
  int thatPhase = beatsin8(7, -64, 64);
  for (int k = 0; k < gNumLeds; k++) {
    int colorIndex =
        cubicwave8((k * 23) + thisPhase) / 2 + cos8((k * 15) + thatPhase) / 2;
    int thisBright = qsuba(colorIndex, beatsin8(8, 0, 96));
    leds[k] = ColorFromPalette(currentPalette, colorIndex, thisBright, LINEARBLEND);
  }
}

// One wave runs across the gem, the other down it, on an axis that turns
// once every 40 s.
static void plasma_badge() {
  const uint32_t ms = get_millisecond_timer();
  const int thisPhase = beatsin8(6, -64, 64);
  const int thatPhase = beatsin8(7, -64, 64);
  const uint8_t cut = beatsin8(8, 0, 96);
  const float th = (ms % 40000UL) / 40000.0f * kTwoPi;
  const float c = cosf(th), s = sinf(th);
  for (int k = 0; k < gNumLeds; k++) {
    const float p = (NX[k] * c + NY[k] * s + 1.0f) * 127.5f;
    const float q = (-NX[k] * s + NY[k] * c + 1.0f) * 127.5f;
    const int colorIndex =
        cubicwave8(static_cast<uint8_t>(lroundf(p * 1.2f) + thisPhase)) / 2 +
        cos8(static_cast<uint8_t>(lroundf(q * 0.8f) + thatPhase)) / 2;
    const int thisBright = qsuba(colorIndex, cut);
    leds[k] = ColorFromPalette(currentPalette, colorIndex, thisBright, LINEARBLEND);
  }
}

// ---------------------------------------------------------------------------
// 4. Noise (noise16_1)
// ---------------------------------------------------------------------------
static void noise16_1_strip() {
  static uint16_t scale = 1000;
  for (uint16_t i = 0; i < gNumLeds; i++) {
    uint16_t shift_x = beatsin8(5);
    uint16_t shift_y = get_millisecond_timer() / 100;
    uint16_t real_x = (i + shift_x) * scale;
    uint16_t real_y = (i + shift_y) * scale;
    uint32_t real_z = get_millisecond_timer() * 20;
    uint8_t noise = inoise16(real_x, real_y, real_z) >> 8;
    uint8_t index = sin8(noise * 3);
    uint8_t bri = noise;
    leds[i] = ColorFromPalette(currentPalette, index, bri, LINEARBLEND);
  }
}

// Noise sampled at each LED's x, y with a tighter zoom, so patches of colour
// cross the badge.
static void noise16_1_badge() {
  const uint32_t ms = get_millisecond_timer();
  const uint8_t sx = beatsin8(5);
  const float sy = ms / 100.0f;
  for (int i = 0; i < gNumLeds; i++) {
    const float u = (kLedX[i] - 10.5f) / 9.0f, v = (kLedY[i] - 8.0f) / 9.0f;
    const uint32_t nx = static_cast<uint32_t>(u * 6000.0f + sx * 1000.0f);
    const uint32_t ny = static_cast<uint32_t>(v * 6000.0f + sy * 1000.0f);
    const uint8_t noise = inoise16(nx, ny, ms * 20) >> 8;
    leds[i] = ColorFromPalette(currentPalette, sin8(noise * 3), noise, LINEARBLEND);
  }
}

// ---------------------------------------------------------------------------
// 5. Sinelon
// ---------------------------------------------------------------------------
static void sinelon_strip() {
  static uint8_t thisbeat = 23;
  static uint8_t thatbeat = 28;
  static uint8_t thisfade = 32;
  static uint8_t thisbri = 255;
  static int myhue = 0;
  fadeToBlackBy(leds, gNumLeds, thisfade);
  int pos1 = beatsin16(thisbeat, 0, gNumLeds - 1);
  int pos2 = beatsin16(thatbeat, 0, gNumLeds - 1);
  leds[(pos1 + pos2) / 2] +=
      ColorFromPalette(currentPalette, myhue++, thisbri, LINEARBLEND);
}

// The two beats drive x and y: a Lissajous curve over the whole badge.
static void sinelon_badge() {
  static uint8_t myhue = 0;
  const uint32_t ms = get_millisecond_timer();
  fadeToBlackBy(leds, gNumLeds, 32);
  float x, y;
  inBoard(beatf(ms, 23), beatf(ms, 28), x, y);
  splat(x, y, ColorFromPalette(currentPalette, myhue++, 255, LINEARBLEND), 6.0f,
        /*add=*/true);
}

// ---------------------------------------------------------------------------
// 6. Serendipity (serendipitous)
// ---------------------------------------------------------------------------
static uint16_t serX = 0x012, serY = 0x015;
static CRGB serendipitousStep() {
  static uint16_t Xorig = 0x012;
  static uint16_t Yorig = 0x015;
  EVERY_N_SECONDS(5) {
    serX = Xorig;
    serY = Yorig;
  }
  uint16_t Xn = serX - (serY / 3);
  uint16_t Yn = serY + (serX / 1.5);
  serX = Xn;
  serY = Yn;
  uint8_t index = (sin8(serX) + cos8(serY)) / 2;
  return ColorFromPalette(currentPalette, index, 255, LINEARBLEND);
}

static void serendipitous_strip() {
  CRGB newcolor = serendipitousStep();
  nblend(leds[map(serX, 0, 65535, 0, gNumLeds - 1)], newcolor, 224);
  fadeToBlackBy(leds, gNumLeds, 6);
}

// X and Y pick a point on the badge, so the mosaic follows the attractor.
static void serendipitous_badge() {
  CRGB newcolor = serendipitousStep();
  float x, y;
  inBoard(serX / 65535.0f, serY / 65535.0f, x, y);
  nblend(leds[nearest(x, y)], newcolor, 224);
  fadeToBlackBy(leds, gNumLeds, 6);
}

// ---------------------------------------------------------------------------
// 7. Sweep (sawtooth)
// ---------------------------------------------------------------------------
static void sawtooth_strip() {
  fadeToBlackBy(leds, gNumLeds, 3);
  int bpm = 10;
  int ms_per_beat = 60000 / bpm;
  int ms_per_led = 60000 / bpm / gNumLeds;
  int cur_led = ((get_millisecond_timer() % ms_per_beat) / ms_per_led) % (gNumLeds);
  leds[cur_led] = ColorFromPalette(currentPalette, 0, 255, LINEARBLEND);
}

// A soft line sweeps across the badge and turns 60 degrees each 6 s beat.
static void sawtooth_badge() {
  const uint32_t ms = get_millisecond_timer();
  fadeToBlackBy(leds, gNumLeds, 3);
  const uint32_t beat = ms / 6000;
  const float ph = (ms % 6000) / 6000.0f;
  const float th = beat * (kTwoPi / 6.0f);
  const float c = cosf(th), s = sinf(th);
  const float pos = -1.2f + 2.4f * ph;
  const CRGB col = ColorFromPalette(currentPalette, 0, 255, LINEARBLEND);
  for (int i = 0; i < gNumLeds; i++) {
    const float p = NX[i] * c + NY[i] * s;
    const float w = 1.0f - fabsf(p - pos) / 0.28f;
    if (w > 0) leds[i] |= scaled(col, w);
  }
}

// ---------------------------------------------------------------------------
// 8. Bars (one_sine_pal)
// ---------------------------------------------------------------------------
static void one_sine_pal_strip() {
  static int8_t thisspeed = 8;
  static uint8_t allfreq = 32;
  static int thisphase = 0;
  static uint8_t thiscutoff = 192;
  static uint8_t bgclr = 0;
  static uint8_t bgbright = 10;
  uint8_t colorIndex = get_millisecond_timer() >> 4;
  thisphase += thisspeed;
  for (int k = 0; k < gNumLeds - 1; k++) {
    int thisbright = qsubd(cubicwave8((k * allfreq) + thisphase), thiscutoff);
    leds[k] = CHSV(bgclr, 255, bgbright);
    leds[k] += ColorFromPalette(currentPalette, colorIndex, thisbright, LINEARBLEND);
    colorIndex += 3;
  }
  bgclr++;
}

// Graded bars travel across the badge on an axis that turns once per 30 s.
static void one_sine_pal_badge() {
  static int thisphase = 0;
  static uint8_t bgclr = 0;
  const uint32_t ms = get_millisecond_timer();
  thisphase += 8;
  const uint8_t base = (ms >> 4) & 255;
  const float th = (ms % 30000UL) / 30000.0f * kTwoPi;
  const float c = cosf(th), s = sinf(th);
  for (int k = 0; k < gNumLeds; k++) {
    const float p = (NX[k] * c + NY[k] * s) * 3.0f;
    const uint8_t w = cubicwave8(static_cast<uint8_t>(lroundf(p * 32.0f) + thisphase));
    const uint8_t b = w > 150 ? static_cast<uint8_t>(min(255L, lroundf((w - 150) * 2.4f))) : 0;
    leds[k] = CHSV(bgclr, 255, 10);
    leds[k] += ColorFromPalette(currentPalette,
                                static_cast<uint8_t>(base + lroundf(p * 3.0f)), b,
                                LINEARBLEND);
  }
  bgclr++;
}

// ---------------------------------------------------------------------------
// 9. Fire (inoise8_fire)
// ---------------------------------------------------------------------------
static void inoise8_fire_strip() {
  static uint32_t xscale = 20;
  static uint32_t yscale = 1;
  static uint8_t index = 0;
  for (int i = 0; i < gNumLeds; i++) {
    index = inoise8(i * xscale, get_millisecond_timer() * yscale * gNumLeds / 255);
    leds[i] = ColorFromPalette(currentPalette, min(i * (index) >> 6, 255), 255,
                               LINEARBLEND);
  }
}

// Heat sits at the bottom and rises with noise: the shape burns from its base.
static void inoise8_fire_badge() {
  const uint32_t ms = get_millisecond_timer();
  for (int i = 0; i < gNumLeds; i++) {
    const float yb = (48.0f - kLedY[i]) / 40.0f;
    const uint8_t n = inoise8(static_cast<uint16_t>(kLedX[i] * 5.0f),
                              static_cast<uint16_t>(kLedY[i] * 6.0f + ms / 7));
    const long idx = lroundf((0.12f + 1.35f * (1.0f - yb)) * n);
    leds[i] = ColorFromPalette(currentPalette, static_cast<uint8_t>(min(255L, idx)),
                               255, LINEARBLEND);
  }
}

// ---------------------------------------------------------------------------
// 10. Blur
// ---------------------------------------------------------------------------
static void blur_strip() {
  uint8_t blurAmount = dim8_raw(beatsin8(3, 64, 192));
  blur1d(leds, gNumLeds, blurAmount);
  uint16_t i = beatsin16(9, 0, gNumLeds - 1);
  uint16_t j = beatsin16(7, 0, gNumLeds - 1);
  uint16_t k = beatsin16(5, 0, gNumLeds - 1);
  uint16_t ms = get_millisecond_timer();
  leds[(i + j) / 2] = CHSV(ms / 29, 100, 255);
  leds[(j + k) / 2] = CHSV(ms / 41, 100, 255);
  leds[(k + i) / 2] = CHSV(ms / 73, 100, 255);
  leds[(k + i + j) / 3] = CHSV(ms / 53, 200, 255);
}

// Blur along the chain; the three points wander in 2D.
static void blur_badge() {
  const uint32_t ms32 = get_millisecond_timer();
  const uint16_t ms = ms32;
  blur2d(dim8_raw(beatsin8(3, 64, 192)));
  const float a = beatf(ms32, 9), b = beatf(ms32, 7), c = beatf(ms32, 5);
  float x0, y0, x1, y1, x2, y2;
  inBoard(a, b, x0, y0);
  inBoard(b, c, x1, y1);
  inBoard(c, a, x2, y2);
  leds[nearest(x0, y0)] = CHSV(ms / 29, 100, 255);
  leds[nearest(x1, y1)] = CHSV(ms / 41, 100, 255);
  leds[nearest(x2, y2)] = CHSV(ms / 73, 100, 255);
  leds[nearest((x0 + x1 + x2) / 3.0f, (y0 + y1 + y2) / 3.0f)] = CHSV(ms / 53, 200, 255);
}

// ---------------------------------------------------------------------------
// 11. Juggle (juggle_pal)
// ---------------------------------------------------------------------------
struct JuggleParams {
  uint8_t numdots = 32;
  uint8_t thisfade = 8;
  uint8_t thisdiff = 16;
  uint8_t thishue = 0;
  uint8_t thisbeat = 5;
  uint8_t lastSecond = 99;
  // The 30 s cycle: 1 dot, then 4, then 8.
  void tick() {
    uint8_t secondHand = (get_millisecond_timer() / 1000) % 30;
    if (lastSecond != secondHand) {
      lastSecond = secondHand;
      switch (secondHand) {
        case 0:
          numdots = 1; thisbeat = 3; thisdiff = 16; thisfade = 2; thishue = 0;
          break;
        case 10:
          numdots = 4; thisbeat = 2; thisdiff = 16; thisfade = 8; thishue = 128;
          break;
        case 20:
          numdots = 8; thisbeat = 1; thisdiff = 0; thisfade = 8; thishue = random8();
          break;
        case 30:
          break;
      }
    }
    fadeToBlackBy(leds, gNumLeds, thisfade);
  }
};
static JuggleParams juggle;

static void juggle_pal_strip() {
  juggle.tick();
  uint8_t curhue = juggle.thishue;
  for (int i = 0; i < juggle.numdots; i++) {
    leds[beatsin16(juggle.thisbeat + i, 0, gNumLeds - 1)] +=
        ColorFromPalette(currentPalette, curhue, 255, LINEARBLEND);
    curhue += juggle.thisdiff;
  }
}

// Each dot orbits the shape at its own tempo.
static void juggle_pal_badge() {
  const uint32_t ms = get_millisecond_timer();
  juggle.tick();
  uint8_t curhue = juggle.thishue;
  for (int i = 0; i < juggle.numdots; i++) {
    float x, y;
    inBoard(beatf(ms, juggle.thisbeat + i),
            beatf(ms, juggle.thisbeat + i, kTwoPi / 4.0f + i * 0.7f), x, y);
    splat(x, y, ColorFromPalette(currentPalette, curhue, 255, LINEARBLEND), 6.0f,
          /*add=*/true);
    curhue += juggle.thisdiff;
  }
}

// ---------------------------------------------------------------------------
// 12. Confetti (confetti_pal): position does not matter, one version.
// ---------------------------------------------------------------------------
static void confetti_pal() {
  static uint8_t thisfade = 8;
  static int thishue = 50;
  static uint8_t thisinc = 1;
  static uint8_t thisbri = 255;
  static int huediff = 256;
  fadeToBlackBy(leds, gNumLeds, thisfade);
  int pos = random16(gNumLeds);
  leds[pos] = ColorFromPalette(currentPalette, thishue + random16(huediff) / 4,
                               thisbri, LINEARBLEND);
  thishue = thishue + thisinc;
}

// ---------------------------------------------------------------------------
typedef void (*EffectFn)();
static const EffectFn kStrip[kNumEffects] = {
    sinechase_strip,  rippless_strip,      plasma_strip,   noise16_1_strip,
    sinelon_strip,    serendipitous_strip, sawtooth_strip, one_sine_pal_strip,
    inoise8_fire_strip, blur_strip,        juggle_pal_strip, confetti_pal};
static const EffectFn kBadge[kNumEffects] = {
    sinechase_badge,  rippless_badge,      plasma_badge,   noise16_1_badge,
    sinelon_badge,    serendipitous_badge, sawtooth_badge, one_sine_pal_badge,
    inoise8_fire_badge, blur_badge,        juggle_pal_badge, confetti_pal};

void drawEffect(uint8_t index, bool map2d) {
  if (index >= kNumEffects) index = 0;
  (map2d ? kBadge : kStrip)[index]();
}
