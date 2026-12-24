# OpenPlay ⚾💃🪞

**8 camera-tracked active TV games for kids aged 5 to 12**, running on an Android phone and shown on the
TV. The phone sits by the TV with its camera facing the room (using the **wide 0.5× rear / 0.7× front
lens** by default so players standing closer stay fully in view); ML Kit pose detection follows the
player's whole body on-device, and the game reacts to real swings, jumps, dances, and reaches.
Nothing is ever recorded, stored, or sent anywhere: camera frames stay 100% on the phone.

Built on the same engine ideas as [PhantomFloor](https://github.com/ximfinity/expert-tribble):
a platform-independent Kotlin core (frame loop, 8 games, procedural GLSL shaders, synthesized
sound) behind a small GL facade, with a thin Android shell for CameraX, ML Kit pose tracking,
TV presentation, and local music playback.

| 8-Game Home Screen | Batter Up! Start (Difficulty & Modes) |
|---|---|
| ![home](docs/screenshots/28_home_eight_games.jpg) | ![title](docs/screenshots/01_title.jpg) |
| **Dance Party!** | **Silly Mirrors (Diagonal Time-Warp Scan)** |
| ![dance](docs/screenshots/37_dance_playing.jpg) | ![time warp](docs/screenshots/43_mirror_time_warp.jpg) |

*All screenshots are rendered from the real GLSL ES 3.00 shaders in headless WebGL2 while scripted
bots play (`tools/render`, see below).*

## Hands-free menus, positions & exit gesture

- **Home screen**: **raise a hand** and a glowing hand cursor follows it across the 4×2 grid;
  **hold it over any game** until its ring fills (or tap on the phone).
- **Pre-game Difficulty & Modes**: every game lets you pick **Rookie (5–7)**, **All-Star (8–10)**,
  or **Pro (11–12+)** — plus gameplay modes or music tracks where available — right on its start
  screen by hovering your hand or tapping, before raising both hands to start.
- **Best position guides**: every game's start screen displays tailored standing/facing instructions
  and repeats them during the 3-2-1 countdown.
- **Hands-free exit anytime**: **cross both arms in an X across your chest** and hold for ~1.8 s
  from any game or menu to jump straight back to the Home screen. The phone's Back button and
  on-screen Home buttons also work.

| Hands-free X-arms exit | Camera framing coach & Best Position |
|---|---|
| ![exit gesture](docs/screenshots/39_exit_gesture.jpg) | ![off to the side](docs/screenshots/02b_off_to_the_side.jpg) |

## The 8 games

### 1. Batter Up! (4 Modes)

Batter Up! includes **4 selectable modes** right on the start screen (each with its own high scores
and custom scoreboard HUD):

- **Classic** — Full baseball rules: balls, strikes, walks, fouls, 3 outs, runners on base, 7
  chasing fielders, and floating outfield bonus stars. Supports **Two players** taking turns at bat
  and **Left-handed batter** stance in Settings.
- **HR Derby** — 10 grooved strike pitches with juiced bat power, longest home run distance (ft),
  HR streaks, and a glowing **2× Golden Money Ball** on pitch 10.
- **Target Blitz** — 12 pitches with 6 floating outfield targets and a consecutive-pitch target
  combo multiplier.
- **Heat Streak** — Survival pitch machine with 3 lives: every hit increases pitch speed and unlocks
  breaking balls, with a glowing **2× Fireball** every 4th hit.

| Classic swing | HR Derby scoreboard |
|---|---|
| ![swing](docs/screenshots/05_swing.jpg) | ![derby](docs/screenshots/40_baseball_derby.jpg) |
| **Count, runners & scoreboard** | **Two players: winner** |
| ![count](docs/screenshots/10_runners_and_count.jpg) | ![winner](docs/screenshots/13_two_player_winner.jpg) |

A cartoon kid stands in the batter's box and mirrors your real swing (smoothed with a One Euro
filter). The pitcher mixes four named pitches:

| Pitch | Speed | Movement |
|---|---|---|
| Fastball | fastest | straight, with a little rise |
| Slider | fast | breaks sideways late, right at the plate |
| Curveball | slower | big drop and a bend away from the batter |
| Slowball | slowest | a floater that comes in late |

| Difficulty | Ages | Pitches | To connect |
|---|---|---|---|
| Rookie | 5–7 | fastballs and slowballs, nearly all strikes | timing only (±0.3 s); closing timing ring |
| All-Star | 8–10 | adds curveballs, 3 in 4 are strikes | timing (±0.2 s) **and** bat height |
| Pro | 11–12+ | all four pitches, more balls to lay off | tighter timing (±0.14 s) and height, no ring, quicker fielders |

### 2. Dance Party! (4 Music Modes + My Music)

A cartoon dance coach grooves on a neon stage, striking 8 distinct dance moves (*Hands Up*,
*Airplane*, *Reach Left/Right*, *Super Flex*, *Disco Left/Right*, *Drop Low*). Mirror the coach
before the 4-beat bar ends to fill your spotlight meter and earn **Good**, **Great**, or **Perfect**
with streak bonuses. Tempo and move variety scale across Rookie, All-Star, and Pro.

Choose from **4 music modes** right on the start screen:
- **Disco Pop**, **Funky Groove**, and **Electro Party** — 3 built-in beat-synced synthesized dance tracks.
- **My Music** — Open Settings → Dance Party! to pick any local **MP3/M4A** song on your phone, or
  leave it cleared to play **Spotify / YouTube Music / Apple Music** uninterrupted in the background
  while the coach and stage lights keep grooving visually.

| Start screen (Difficulty & 4 Music Modes) | Live neon stage |
|---|---|
| ![dance title](docs/screenshots/36_dance_title.jpg) | ![dance playing](docs/screenshots/37_dance_playing.jpg) |

### 3. Silly Mirrors (27 Camera Tricks)

A full-screen hands-free funhouse mirror, freeze-frame Time-Warp Scan studio, live Emoji Face booth,
and wild camera lens playground with **27 interactive effects** across 4 modes (automatically switching
CameraX/ML Kit capture to higher-resolution RGBA frames):

- **Mirrors (8)** — Giant Head, Tiny Face (tracked live to your face), Wiggly Wave, Swirl Vortex,
  Tall & Skinny, Wide & Squishy, Twin Mirror (symmetry), and 6-way Kaleidoscope.
- **Time Warp (5)** — Freeze-frame laser pan scans in **Vertical ↓**, **Horizontal →**,
  **Diagonal ↘**, **Flip Diagonal ↙**, and **Radial ◎** sweeps with a Polaroid freeze reveal and
  shutter flash (sweep speed scales with Difficulty).
- **Emoji Faces (7)** — Live face-tracked cartoon masks (**Laughing Cry**, **Cool Shades**,
  **Heart Eyes**, **Silly Clown**, **Space Alien**, **Robo Bot**, and **Royal Kitty** crown +
  twitching ears over your real face) plus hand-wave floating stickers.
- **Wild Lenses (7)** — **Quad Clone** (2×2 Warhol pop-art grid), **Heat Vision** (rainbow thermal),
  **8-Bit Pixel**, **Comic Hero**, **Neon X-Ray**, **Ghost Trail** (rainbow motion echo), and
  **Upside-Down World**.

Hover your hand over **`< Prev`**, **`Next >`**, **`Freeze!` / `Scan Again`**, **`Mode`**,
**`Random!`**, or **`Home`** (or tap on the phone) anytime.

| Start screen | Diagonal Time-Warp Scan |
|---|---|
| ![mirror title](docs/screenshots/41_mirror_title.jpg) | ![time warp](docs/screenshots/43_mirror_time_warp.jpg) |
| **Live Emoji Face (Laughing Cry)** | **Wild Lens (Quad Clone Pop Art)** |
| ![emoji](docs/screenshots/44_mirror_emoji_laugh.jpg) | ![quad clone](docs/screenshots/46_mirror_quad_clone.jpg) |

### 4. Temple Quest

A jungle adventure in four timed challenges — finish each in time to win its gem:
1. **River crossing**: paddle a raft past crocodiles by pulling your arms down like paddles.
2. **Temple wall**: climb by reaching up to the glowing stone with the matching hand.
3. **Boulder run**: step left or right to dodge boulders and duck under logs.
4. **The golden monkey**: grab five statue pieces from shelves and stack them on the pedestal from
   bottom to top so the treasure door slides open.

| River crossing | Golden monkey |
|---|---|
| ![river](docs/screenshots/22_temple_river.jpg) | ![monkey](docs/screenshots/25_temple_monkey_build.jpg) |

### 5. Bubble Pop

Bubbles drift up over a sunny meadow — pop them with your hands! Rainbow bubbles are worth 30,
golden star bubbles 100, and quick pops build a combo. One minute per round; great for the youngest
players.

![bubble pop](docs/screenshots/27_bubble_pop.jpg)

### 6. Hoop Shot

Hold the ball at your chest, then **push both hands up toward the hoop** to shoot. Upward speed sets
distance and aim sets left/right. Baskets score 100, swishes 150, with streak bonuses; on All-Star
and Pro the hoop slides side to side.

### 7. Fruit Chop

Fruit flies up from below — **swipe your hands fast** to slice it in half! Melons and golden fruit
pay the most, multi-slices build combos, and prickly cactus balls cost points.

### 8. Mini Golf

Six top-down holes with walls and sliding gates. **Hold your hands together low** like a putter,
**lean** left/right to aim, **swing back** (farther hits harder), and **swing through** to putt.
Hole-in-one 500, birdie 300, par 200; Rookies get 4 holes with a bigger cup and aim assist.

| Hoop Shot | Fruit Chop | Mini Golf |
|---|---|---|
| ![hoops](docs/screenshots/32_hoops_basket.jpg) | ![fruit](docs/screenshots/33_fruit_chop.jpg) | ![golf](docs/screenshots/34_golf_backswing.jpg) |

## Settings & wide-angle camera

Every game remembers its own difficulty and mode (changeable right on each start screen or in the
Settings gear, top right). Opening Settings automatically pauses active gameplay and local music.
Global settings include:

- **Front / Back camera** and **Wide lens (0.5× rear / 0.7× front)** — enabled by default using
  Camera2 focal-length selection and `zoomState.minZoomRatio` with `960×720` pose analysis so
  players closer to the TV stay fully in frame. The active zoom ratio is shown in the Settings status bar.
- **Camera window with tips** — corner live skeleton preview framed green when well-placed and amber
  with framing tips (*Too close*, *Too far*, *Move this way*) when not. Automatically hidden during
  full-screen Silly Mirrors play.
- **Mirror** and **Sound effects**, plus **Dance Party! music** (local MP3/M4A picker or background
  music app) and Batter Up!'s **Two players** / **Left-handed batter** toggles.

## Game art

Cartoon art lives in `app/src/main/assets/art/` as palette-compressed transparent PNG sprites and
16:9 JPEG backdrops. Delete any asset and the game falls back cleanly to procedural GLSL shapes.
Each screen frees its textures on exit so only one screen's art stays in memory at a time.

| file | where |
|---|---|
| `logo_openplay`, `bg_home`, `tile_*` (all 8 games), `hand_cursor` | home screen and hand cursor |
| `trophy`, `medal` | game-over screen (medal for a new high score) |
| `pitcher`, `fielder`, `target_50`, `target_100`, `target_200`, `target_300` | Batter Up! |
| `bg_idol`, `bg_river`, `bg_climb`, `idol_*`, `gem`, `rock`, `log`, `raft`, `croc`, `handhold` | Temple Quest |
| `bg_meadow` | Bubble Pop |
| `bg_gym`, `basketball`, `hoop` | Hoop Shot |
| `bg_fruit`, `fruit_melon`, `fruit_orange`, `fruit_apple`, `fruit_lemon`, `fruit_golden`, `cactus_ball` | Fruit Chop |
| `bg_golf`, `golf_flag` | Mini Golf |

Moving scenes and camera effects (`ballpark.frag`, `temple.frag`, `dance.frag`, `mirror.frag`) use
live procedural GLSL ES 3.00 shaders.

## Setup

1. Install the debug APK on an Android 8+ phone (download `OpenPlay-debug-apk` from the latest green
   **Build APK** workflow run in GitHub Actions).
2. Show the game on the TV via either:
   - **Screen mirroring**: Screen Cast / Smart View / Chromecast mirroring.
   - **Second display**: HDMI (USB-C) adapter or wireless presentation — the game plays on the TV
     while the phone acts as a touchpad remote.
3. Prop the phone below or beside the TV facing the room, about 2–3 m (7–10 ft) back (or closer with
   Wide lens on).
4. Raise a hand to pick a game, hover or tap Difficulty/Mode, raise both hands to start, and cross
   arms in an **X** anytime to return Home. No camera? Tap or drag on the screen to play.

## Project layout

```
core/   Platform-independent Kotlin (builds and tests on any JVM)
  engine/   GameEngine (frame loop, pause, input), GameSettings, TouchInput
  pose/     BodyPose, PoseSmoother (One Euro), BodyMapper, HandCursor, SwingDetector, PoseCoach
  three/    Vec3, Camera3D (shared with ray-traced shaders)
  games/    Screen, HomeScreen (8-game 4x2 grid), CameraGame (start pills, positions, X-arms exit),
            baseball/ (4 modes), temple/, bubbles/, hoops/, fruit/, golf/, dance/ (4 songs), mirror/ (27 tricks)
  gl/       GLES 3.0 facade, instanced SpriteBatch, TextRenderer, ImageRenderer
  audio/    Real-time SoundMixer, synthesized Sfx & musical notes, Ambience
app/    Android shell: CameraX + Camera2 wide lens, ML Kit pose, GLSurfaceView, TvPresentation, MediaPlayer, Prefs
  src/main/assets/shaders/   ballpark.frag, temple.frag, meadow.frag, dance.frag, mirror.frag, menu.frag, shape.frag, ...
tools/render/replay.js       Replays recorded GL logs in headless Chromium WebGL2 -> PNG
```

## Building and testing

```bash
./gradlew :core:test assembleDebug        # all JVM game tests + Android debug APK
CORE_ONLY=1 ./gradlew :core:test          # core tests only on any machine with JDK 17+
```

Bot playtests feed realistic ML Kit-style poses through the real engine across all 8 games, modes,
and difficulties. To render screenshots locally with the real shaders:

```bash
./gradlew :core:test --tests '*RenderFrames*' -Drender.out=$PWD/render-out
npm install --no-save playwright && npx playwright install chromium
node tools/render/replay.js render-out render-out/png
```

GitHub Actions (`.github/workflows/build.yml`) runs all tests, renders screenshots, and uploads
`OpenPlay-debug-apk` + screenshots on every push.

## More game ideas for 5–12 year olds

- **Goalie**: dive and stretch to block soccer shots (hands and body as the save area).
- **Jump the Rope / Hurdles**: jump detection from hip height on a colorful running track.
- **Wall Dodge (Hole in the Wall)**: fit your body through cut-outs in approaching walls.
- **Simon Says / Body Spelling**: form letters, numbers, and silly shapes with your body.
- **Tennis / Ping-Pong**: rallies against a friendly robot, reusing the bat swing detector.
