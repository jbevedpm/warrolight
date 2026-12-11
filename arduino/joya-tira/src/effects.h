#ifndef JOYA_TIRA_EFFECTS_H
#define JOYA_TIRA_EFFECTS_H

#define USE_GET_MILLISECOND_TIMER
#include <FastLED.h>

// Room for the longest strip. The real count is chosen from the remote.
static constexpr uint16_t kMaxLeds = 300;
static constexpr uint8_t kNumEffects = 12;

// How the strip is laid out.
enum Shape : uint8_t {
  kShapeStrip = 0,   // a loose strip: LEDs on a straight line
  kShapeJoya2D = 1,  // minijoya2d gem outline, starting bottom left, see effects.cpp
  kNumShapes = 2,
};

extern CRGB leds[kMaxLeds];
extern uint16_t gNumLeds;  // LEDs in use, 1..kMaxLeds
extern CRGBPalette16 currentPalette;

extern const char* const kEffectNames[kNumEffects];

// Lays out `numLeds` LEDs for `shape` and clears the LEDs. Call again whenever
// the shape or the count changes.
void effectsInit(Shape shape, uint16_t numLeds);

// Draw one 17 ms frame of effect `index` into leds[0..gNumLeds).
// `map2d` picks the version driven by each LED's position; false picks the
// version that runs along the chain, as JoyaBikes did.
void drawEffect(uint8_t index, bool map2d);

#endif  // JOYA_TIRA_EFFECTS_H
