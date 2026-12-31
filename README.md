# OpenPlay ⚾💃🪞⚔️

**12 camera-tracked active TV games for kids aged 5 to 12** — including **4 ray-traced 3D motion
games** — running on an Android phone and shown on the TV. The phone sits by the TV with its camera
facing the room (using the **wide 0.5× rear / 0.7× front lens** by default so players standing closer
stay fully in view); ML Kit pose detection follows the player's whole body on-device, and the game
reacts to real swings, saber slashes, kart steering, diving saves, sword & shield blocks, jumps, and
dances. Nothing is ever recorded, stored, or sent anywhere: camera frames stay 100% on the phone.

Built on the same engine ideas as [PhantomFloor](https://github.com/ximfinity/expert-tribble):
a platform-independent Kotlin core (frame loop, 12 games, ray-traced procedural GLSL ES 3.00 shaders,
synthesized sound) behind a small GL facade, with a thin Android shell for CameraX, ML Kit pose
tracking, TV presentation, and local music playback.

| 12-Game Home Screen (4×3 Grid) | Neon Beat Slasher 3D |
|---|---|
| ![home](docs/screenshots/28_home_twelve_games.jpg) | ![saber](docs/screenshots/47_saber_playing.jpg) |
| **Turbo Kart Racer 3D (Neon Tokyo)** | **Dragon Knight 3D (Dragon Boss)** |
| ![racer tokyo](docs/screenshots/49_racer_tokyo.jpg) | ![dragon knight](docs/screenshots/51_knight_dragon.jpg) |

*All screenshots are rendered from the real GLSL ES 3.00 shaders in headless WebGL2 while scripted
bots play (`tools/render`, see below).*

## Hands-free menus, positions & exit gesture

- **Home screen**: **raise a hand** and a glowing hand cursor follows it across the 4×3 grid;
  **hold it over any game** until its ring fills (or tap on the phone).
- **Pre-game Difficulty & Modes**: every game lets you pick **Rookie (5–7)**, **All-Star (8–10)**,
  or **Pro (11–12+)** (where skill levels apply) — plus gameplay modes, circuits, or music tracks —
  right on its start screen by hovering your hand or tapping, before raising both hands to start.
- **Best position guides**: every game's start screen displays tailored standing/facing instructions
  and repeats them during the 3-2-1 countdown.
- **Hands-free exit anytime**: **cross both arms in an X across your chest** and hold for ~1.8 s
  from any game or menu to jump straight back to the Home screen. The phone's Back button and
  on-screen Home buttons also work.

| Hands-free X-arms exit | Camera framing coach & Best Position |
|---|---|
| ![exit gesture](docs/screenshots/39_exit_gesture.jpg) | ![off to the side](docs/screenshots/02b_off_to_the_side.jpg) |

## The 12 games

### 1. Beat Slasher 3D (Cyberpunk Rhythm Sabers + Live Spotify BPM Lock)

Step into a ray-traced 3D cyberpunk neon tunnel with a glossy wet-mirror floor reflecting hexagonal
light arches, audio-reactive twin skyscraper EQ towers, and sweeping volumetric ceiling lasers!
Wield a **Cyan left saber** and **Magenta right saber** to slice approaching directional 3D cubes
and golden star orbs on the beat while ducking or sidestepping red laser walls.

- **Cyber Pulse (138 BPM — Synthwave / Electro House)**, **Hyper Drift (152 BPM — Future Bass /
  Hyperpop EDM)**, and **Neon Overdrive (170 BPM — Liquid Drum & Bass)** — 3 bundled stereo studio
  OGG soundtracks synced directly to the cube chart, EQ pillars, and laser show.
- **My Music (Spotify / YouTube Music / Local MP3)** — Locks live onto any song playing in the room
  using the on-device beat & tempo tracker (`AudioBeatDetector`), spawning beats directly to your
  real music!

### 2. Turbo Kart 3D (Motion Kart Racing — 3 Scenic Circuits + Boost Blitz)

Hold an invisible **steering wheel** with both hands (tilt hands or lean left/right to carve turns!),
sweep through golden coin arcs and glowing cyan boost pads, weave past rival karts, and **raise
both hands high** when your meter fills to fire **NITRO BOOST!** with twin plasma exhaust flames
and radial speed lines! Each circuit comes with its own high-BPM stereo arcade soundtrack:

- **Sunset Coast (146 BPM — Tropical Brass-Funk Fusion)** — Sweeping coastal highway beside turquoise
  ocean waves, arched tropical palms, and a glowing sunset sky.
- **Canyon Rush (156 BPM — Turbo Synth-Rock)** — Red-rock desert mesas, golden dust haze, and
  sweeping switchbacks.
- **Neon Tokyo (164 BPM — Japanese Eurobeat Drift)** — Midnight cyberpunk highway with a glowing
  synthwave moon, illuminated skyscraper skyline, and neon light pylons.
- **Boost Blitz (174 BPM — Hyper Arcade Drum & Bass)** — 60-second turbo coin & nitro rush with
  extra boost pads!

| Beat Slasher 3D | Turbo Kart 3D (Sunset Coast) |
|---|---|
| ![saber](docs/screenshots/47_saber_playing.jpg) | ![racer coast](docs/screenshots/48_racer_coast.jpg) |

### 3. Super Goalie 3D (Twilight Championship Stadium Penalty Defense)

Stand inside a 3D goal frame looking out across a ray-traced twilight championship pitch with
mowed grass stripes, crisp chalk lines, a two-tier cheering crowd with camera flashes, and towering
volumetric floodlights. Watch the 3D striker wind up and blast **Power Shots**, **Curveballs**,
**Chip Lobs**, and blazing **2× Fireballs** — stretch, step, jump, or dive with glowing goalkeeper
gloves to punch shots back onto the field!

- **10 Kicks** (World Cup shootout), **Survival** (3 lives, faster every save), and **Fireball Blitz**
  (60 s rapid-fire barrage packed with 2× Fireballs).

### 4. Dragon Knight 3D (First-Person Castle Sword & Shield Defense)

Defend a ray-traced twilight medieval castle courtyard complete with wet cobblestones, glowing floor
runes, crenelated stone walls, arched gothic watchtowers, royal banners, and flickering torches:

- **Right arm**: swing your radiant **Excalibur broadsword** to slash charging 3D Goblin Raiders.
- **Left arm**: raise your hand to summon the glowing sapphire **Aegis Rune Shield** and **reflect
  Dragon Fireballs straight back** into the hovering Crimson Fire Dragon boss!
- **Duck**: crouch under fiery Dragon flame waves!
- **Castle Defense** (65 s siege), **Dragon Boss** (drain the Crimson Dragon's HP bar to claim
  victory!), and **Endless Siege** (5-heart survival gauntlet).

| Super Goalie 3D | Dragon Knight 3D |
|---|---|
| ![goalie](docs/screenshots/50_goalie_save.jpg) | ![knight](docs/screenshots/51_knight_dragon.jpg) |

### 5. Batter Up! (4 Modes)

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

### 6. Dance Party! (14 Music Modes + Live Beat & Tempo DJ Gauges)

A cartoon dance coach grooves on a neon concert stage — complete with twin spinning mirror disco
balls, 6 sweeping volumetric spotlights, thumping speaker towers, a 24-band reactive LED equalizer
wall, cheering glowstick crowd, and glossy reflective LED dance floor — striking 8 distinct dance
moves (*Hands Up*, *Airplane*, *Reach Left/Right*, *Super Flex*, *Disco Left/Right*, *Drop Low*).
Mirror the coach before the 4-beat bar ends to fill your spotlight meter and earn **Good**,
**Great**, or **Perfect** with streak bonuses.

An on-screen **DJ Tempo & Beat Gauge Console** displays a curved **60–180 BPM speedometer with a
live sweeping needle**, a **pulsing Beat Core + 4 glowing measure pads (1–4)**, and an **8-bar
audio spectrum VU meter**:

- **Nu-Disco Pop (128 BPM)**, **K-Pop Bounce (134 BPM)**, and **Electro Party (144 BPM — Eurodance)**
  — 3 bundled full-length stereo studio OGG soundtracks driving the neon stage lights, equalizer
  wall, and DJ console in exact BPM lockstep.
- **10 Kids Nursery-Rhyme Dance Remixes (106–132 BPM)** — *Twinkle Trap*, *Wheels On The Beat*,
  *Humpty Bounce*, *Old Mac Pop*, *Itsy Bitsy Flow*, *Baa Baa Disco*, *Hickory House*,
  *Row Row Bounce*, *Jack & Jill Funk*, and *Mary's Dance Jam* — browseable hands-free with `<` / `>`
  arrows right on the TV start screen or in Settings.
- **My Music (Spotify / YouTube Music / Local MP3)** — Play any song from **Spotify, YouTube Music,
  Apple Music**, or a local MP3/M4A file in Settings. With optional microphone permission, the
  on-device **real-time Beat & Tempo Tracker** listens to the room audio (`AudioRecord` 4-band
  crossover + spectral-flux onset detector + BPM lock), locking the coach's dance groove, spotlights,
  LED wall, beat pads, and BPM speedometer straight onto the real song!

| Start screen (Difficulty & 4 Music Modes) | Live Spotify BPM & Beat Lock (`127 BPM · LIVE LOCK`) |
|---|---|
| ![dance title](docs/screenshots/36_dance_title.jpg) | ![dance spotify](docs/screenshots/38_dance_spotify_live.jpg) |
| **Built-in Track Neon Concert Stage** | **Hands-free X-arms exit** |
| ![dance playing](docs/screenshots/37_dance_playing.jpg) | ![exit gesture](docs/screenshots/39_exit_gesture.jpg) |

### 7. Silly Mirrors (27 Camera Tricks + Hands-Free Auto-Cycle)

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

**Kid-friendly Hands-Free Auto-Cycle** is **ON by default** (and Silly Mirrors has **no skill
levels** — its start screen and Settings drawer show only **Camera category** and **Auto-cycle**
choices!). A glowing countdown bar inside the bottom banner shows when the next filter arrives, and
Auto-Cycle smartly pauses whenever you **Freeze!** a shot or while a **Time-Warp Scan** is sweeping.
Hover your hand (or tap) on **`Auto: ON`** (`Auto: Category`) → **`Auto: Mix`** (`Auto: Mix All`
across all 27 effects) → **`Auto: OFF`** (`Manual`), alongside **`< Prev`**, **`Next >`**,
**`Freeze!` / `Scan Again`**, **`Mode`**, and **`Random!`**.

| Start screen (Category & Auto-Cycle) | Funhouse Giant Head + Auto-Cycle Countdown |
|---|---|
| ![mirror title](docs/screenshots/41_mirror_title.jpg) | ![giant head](docs/screenshots/42_mirror_giant_head.jpg) |
| **Diagonal Time-Warp Scan** | **Live Emoji Face (Laughing Cry)** |
| ![time warp](docs/screenshots/43_mirror_time_warp.jpg) | ![emoji](docs/screenshots/44_mirror_emoji_laugh.jpg) |

### 8. Temple Quest (Full Quest or Single Stage)

A jungle adventure in four timed challenges — play the **Full Quest** or jump straight into
**River**, **Climb**, **Boulders**, or **Statue** from the start screen or Settings:
1. **River crossing**: paddle a raft past crocodiles with water wakes, ripples, and fireflies by
   pulling your arms down like paddles.
2. **Temple wall**: climb by reaching up to the glowing stone handholds with the matching hand.
3. **Boulder run**: sprint through a flickering torchlit Mayan stone corridor, stepping left/right
   on glowing lane pads to dodge boulders and ducking under hanging logs.
4. **The golden monkey**: grab five statue pieces from shelves in a sunbeam-lit shrine and stack
   them on the glowing pedestal from bottom to top so the treasure door slides open.

| River crossing | Torchlit boulder run | Golden monkey |
|---|---|---|
| ![river](docs/screenshots/22_temple_river.jpg) | ![boulders](docs/screenshots/24_temple_boulders.jpg) | ![monkey](docs/screenshots/25_temple_monkey_build.jpg) |

### 9. Bubble Pop (60s Rush · 90s Long · Chill Pop)

Bubbles drift up over a sunny meadow with fluttering butterflies and sunlit pollen motes — pop them
with glowing hand halos for rainbow splash rings! Choose **60s Rush**, **90s Long**, or endless
no-timer **Chill Pop** for younger kids. Rainbow bubbles are worth 30, golden star bubbles 100, and
quick pops build a combo.

![bubble pop](docs/screenshots/27_bubble_pop.jpg)

### 10. Hoop Shot (60s Arcade · 10 Shots · Moving Hoop)

Hold the ball at your chest, then **push both hands up toward the hoop** to shoot. Choose **60s
Arcade**, a **10 Shots** shootout contest, or **Moving Hoop** (gliding backboard on every level).
Hit 3+ in a row to go **ON FIRE!** with blazing shot trails and a fiery hoop aura.

### 11. Fruit Chop (Classic · Zen · Frenzy)

Fruit flies up from below — **swipe your hands fast** with neon katana blade trails to slice it in
half with juicy splash bursts! Choose **Classic**, **Zen (No Cactus)** for pure fruit slicing with
zero cactus penalties, or **Frenzy** for rapid multi-fruit waves and extra orbiting-star golden
fruit.

### 12. Mini Golf (Standard · Full 6 Holes · Quick 3 Holes)

Top-down holes with checkerboard mowed putting turf, 3D-beveled brass-bolted timber rails, walls,
and sliding gates. Choose **Standard**, **Full 6 Holes** (on any level), or **Quick 3 Holes**.
**Hold your hands together low** like a chrome mallet putter, **lean** left/right with a dotted aim
trajectory, **swing back** (farther hits harder), and **swing through** to putt.

| Hoop Shot | Fruit Chop | Mini Golf |
|---|---|---|
| ![hoops](docs/screenshots/32_hoops_basket.jpg) | ![fruit](docs/screenshots/33_fruit_chop.jpg) | ![golf](docs/screenshots/34_golf_backswing.jpg) |

## Context-aware Settings & wide-angle camera

Opening Settings (gear icon, top right) pauses active gameplay and automatically adapts to the exact
game you are in — showing only that game's relevant mode/category/track chips, game-specific
options (such as **Auto-cycle** for Silly Mirrors, **Two players** / **Left-handed batter** for
Batter Up!, or **My Music** for Dance Party!), and **Difficulty** (hidden for Silly Mirrors) with a
1-line note of what difficulty tunes for that game, plus a quick **Back to Home screen** button.
Global camera & sound settings include:

- **Front / Back camera** and **Wide lens (0.5× rear / 0.7× front)** — enabled by default using
  Camera2 focal-length selection and `zoomState.minZoomRatio` with `960×720` pose analysis so
  players closer to the TV stay fully in frame. The active zoom ratio is shown in the Settings status bar.
- **Camera window with tips** — corner live skeleton preview framed green when well-placed and amber
  with framing tips (*Too close*, *Too far*, *Move this way*) when not. Automatically hidden during
  full-screen Silly Mirrors play.
- **Mirror** and **Sound effects**, plus **Dance Party! music** (local MP3/M4A picker or background
  music app) and Batter Up!'s **Two players** / **Left-handed batter** toggles.

## Game art

Cartoon art and 3D hero sprites live in `app/src/main/assets/art/` as palette-compressed transparent
PNG sprites and 16:9 JPEG backdrops. Delete any asset and the game falls back cleanly to procedural
GLSL shapes. Each screen frees its textures on exit so only one screen's art stays in memory at a time.

| file | where |
|---|---|
| `logo_openplay`, `bg_home`, `tile_*` (all 12 games), `hand_cursor` | home screen and hand cursor |
| `trophy`, `medal` | game-over screen (medal for a new high score) |
| `kart_player`, `kart_rival` | Turbo Kart 3D |
| `soccer_ball`, `goalie_glove` | Super Goalie 3D |
| `dragon_boss`, `goblin_raider`, `knight_shield` | Dragon Knight 3D |
| `pitcher`, `fielder`, `target_50`, `target_100`, `target_200`, `target_300` | Batter Up! |
| `bg_idol`, `bg_river`, `bg_climb`, `idol_*`, `gem`, `rock`, `log`, `raft`, `croc`, `handhold` | Temple Quest |
| `bg_meadow` | Bubble Pop |
| `bg_gym`, `basketball`, `hoop` | Hoop Shot |
| `bg_fruit`, `fruit_melon`, `fruit_orange`, `fruit_apple`, `fruit_lemon`, `fruit_golden`, `cactus_ball` | Fruit Chop |
| `bg_golf`, `golf_flag` | Mini Golf |

Moving 3D worlds and camera effects (`saber.frag`, `racer.frag`, `goalie.frag`, `knight.frag`,
`ballpark.frag`, `temple.frag`, `dance.frag`, `mirror.frag`) use live procedural GLSL ES 3.00 shaders.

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
  games/    Screen, HomeScreen (12-game 4x3 grid), CameraGame (start pills, positions, X-arms exit),
            saber/ (3D rhythm sabers), racer/ (3D kart racing), goalie/ (3D penalty saves), knight/ (3D sword & shield),
            baseball/ (4 modes), temple/, bubbles/, hoops/, fruit/, golf/, dance/ (4 songs), mirror/ (27 tricks)
  gl/       GLES 3.0 facade, instanced SpriteBatch, TextRenderer, ImageRenderer
  audio/    Real-time SoundMixer, synthesized Sfx & musical notes, Ambience, BeatTracker (live BPM & beat lock)
app/    Android shell: CameraX + Camera2 wide lens, ML Kit pose, GLSurfaceView, TvPresentation, AudioBeatDetector, MediaPlayer, Prefs
  src/main/assets/shaders/   saber.frag, racer.frag, goalie.frag, knight.frag, ballpark.frag, temple.frag, dance.frag, mirror.frag, ...
  src/main/assets/music/     10 high-BPM stereo OGG soundtracks (Beat Slasher, Dance Party, Turbo Kart)
tools/music/                 Local ComfyUI + MiniMax Music 3 MCP soundtrack generator & prompt manifest
tools/render/replay.js       Replays recorded GL logs in headless Chromium WebGL2 -> PNG
```

## Building and testing

```bash
./gradlew :core:test assembleDebug        # all JVM game tests + Android debug APK
CORE_ONLY=1 ./gradlew :core:test          # core tests only on any machine with JDK 17+
```

### Regenerating soundtracks locally with ComfyUI + MiniMax MCP

Replace any or all 10 bundled tracks (`app/src/main/assets/music/*.ogg`) using your own local
**ComfyUI + MiniMax Music 3** Streamable HTTP / SSE MCP server (with automatic direct ComfyUI REST
fallback on port `8188`). See [`tools/music/README.md`](tools/music/README.md) for all flags:

```bash
# Inspect your local MCP server tools & schemas
python3 tools/music/generate_comfy_minimax.py --mcp-url http://127.0.0.1:8080/mcp --inspect

# Generate all 10 high-BPM tracks -> app/src/main/assets/music/*.ogg
python3 tools/music/generate_comfy_minimax.py --mcp-url http://127.0.0.1:8080/mcp
```

Bot playtests feed realistic ML Kit-style poses through the real engine across all 12 games, modes,
and difficulties. To render screenshots locally with the real shaders:

```bash
./gradlew :core:test --tests '*RenderFrames*' -Drender.out=$PWD/render-out
npm install --no-save playwright && npx playwright install chromium
node tools/render/replay.js render-out render-out/png
```

GitHub Actions (`.github/workflows/build.yml`) runs all tests, renders screenshots, and uploads
`OpenPlay-debug-apk` + screenshots on every push.

## More game ideas for 5–12 year olds

- **Sky Wings**: spread your arms like a glider and bank through floating 3D sky rings.
- **Shape Wall Dodge (Hole in the Wall)**: fit your body through cut-outs in approaching 3D walls.
- **Jump the Rope / Hurdles**: jump detection from hip height on a colorful running track.
- **Simon Says / Body Spelling**: form letters, numbers, and silly shapes with your body.
- **Tennis / Ping-Pong**: 3D rallies against a friendly robot, reusing the bat swing detector.
