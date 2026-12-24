# OpenPlay ⚾

Camera-tracked active games for kids aged 5 to 12, running on an Android phone and shown on the
TV. The phone sits by the TV with its camera facing the room; ML Kit pose detection follows the
player's whole body, and the game reacts to real swings, jumps and reaches. Nothing is recorded
or sent anywhere: camera frames are turned into a stick-figure pose on the phone, and the only
picture shown is a small live camera window on screen.

Built on the same engine ideas as [PhantomFloor](https://github.com/ximfinity/expert-tribble):
a platform-independent Kotlin core (frame loop, games, procedural GLSL shaders, synthesized
sound) behind a small GL facade, with a thin Android shell for the camera, ML Kit and output.

| Title | Swing! |
|---|---|
| ![title](docs/screenshots/01_title.jpg) | ![swing](docs/screenshots/05_swing.jpg) |
| **Count, runners and the scoreboard** | **Two players: who won** |
| ![count](docs/screenshots/10_runners_and_count.jpg) | ![winner](docs/screenshots/13_two_player_winner.jpg) |

*Screenshots are rendered from the real shaders in headless WebGL2 while a bot plays
(`tools/render`, see below).*

## The home screen

The app opens on a menu of games, played with no remote: **raise a hand** and a glowing hand
cursor follows it (your arm's reach covers the whole TV), then **hold it over a game** until its
ring fills. Every game's title screen shows its **best standing position** (and repeats it during
the 3-2-1 countdown) along with a **Home** button in the corner. At any point — even mid-game —
**cross both arms in an X across your chest** and hold briefly to exit straight back to the home
screen hands-free. The phone's Back button and tapping also work.

![home](docs/screenshots/28_home_six_games.jpg)

## Dance Party!

A cartoon dance coach grooves on a glowing neon stage, striking a sequence of dance moves (Hands
Up, Airplane, Reach Left/Right, Super Flex, Disco Left/Right, Drop Low). Mirror the coach's moves
before the 4-beat bar finishes to fill your spotlight meter and score **Good**, **Great**, or
**Perfect** with streak bonuses. Pick between **Disco Pop**, **Funky Groove**, **Electro Party**,
or **My Music** right on the start screen — in **My Music** mode, pick a local MP3/M4A file in
Settings or leave it empty to play **Spotify / YouTube Music** in the background while the coach
grooves visually to the beat. Tempo and move variety scale across Rookie, All-Star, and Pro.

## Silly Mirrors

A full-screen hands-free funhouse mirror, freeze-frame Time-Warp Scan studio, Emoji Face booth, and
wild camera lens playground with **27 interactive camera tricks** across 4 modes:

- **Mirrors** — Giant Head, Tiny Face (tracked live to your face), Wiggly Wave, Swirl Vortex, Tall & Skinny, Wide & Squishy, Twin Mirror, and 6-way Kaleidoscope.
- **Time Warp** — Freeze-frame laser pan scans in **Vertical ↓**, **Horizontal →**, **Diagonal ↘**, **Flip Diagonal ↙**, and **Radial ◎** sweeps with a Polaroid freeze reveal.
- **Emoji Faces** — Live face-tracked cartoon masks (**Laughing Cry**, **Cool Shades**, **Heart Eyes**, **Silly Clown**, **Space Alien**, **Robo Bot**, and **Royal Kitty** crown + ears) plus hand-wave floating stickers!
- **Wild Lenses** — **Quad Clone** (2×2 Pop-Art Warhol grid), **Heat Vision** (thermal infrared), **8-Bit Pixel**, **Comic Hero**, **Neon X-Ray**, **Ghost Trail** (rainbow motion echo), and **Upside-Down World**.

Hover your hand over **< Prev**, **Next >**, **Freeze! / Scan Again**, **Mode**, or **Random!**
(or tap on the phone) to switch tricks anytime, and cross arms in an X to go Home.

## Temple Quest

A jungle adventure in four challenges, each against the clock. Finish one in time to win its gem
(and a time bonus); the next challenge starts either way.

1. **River crossing**: paddle a raft past the crocodiles by pulling your arms down like paddles.
   Alternating left and right is fastest.
2. **Temple wall**: climb by reaching up to the glowing stone with the hand on that side.
3. **Boulder run**: step left or right to dodge boulders rolling down a torch-lit corridor, and
   duck under the logs.
4. **The golden monkey**: the statue is in five pieces on shelves around the room. Hold your hand
   on a piece to grab it, carry it to the pedestal and build the monkey from the bottom up: base,
   legs, body, arms, head. Finish it and the treasure door slides open.

| River | Golden monkey |
|---|---|
| ![river](docs/screenshots/22_temple_river.jpg) | ![monkey](docs/screenshots/25_temple_monkey_build.jpg) |

## Bubble Pop

Bubbles drift up over a sunny meadow: pop them with your hands. Rainbow bubbles are worth 30,
golden star bubbles 100, and quick pops in a row build a combo. One minute per round; a great
first game for the youngest players.

![bubble pop](docs/screenshots/27_bubble_pop.jpg)

## Hoop Shot

Hold the ball at your chest, then **push both hands up toward the hoop** to shoot. How fast the
hands go up sets the distance (too soft falls short, too hard bangs off the board) and where they
point sets left and right. A basket is 100, a swish 150, and baskets in a row build a streak. On
All-Star and Pro the hoop slides from side to side. One minute per round.

## Fruit Chop

Fruit flies up from below: **swipe your hands fast** to chop it in half. Melons are worth more,
the golden fruit the most, and chopping several with one swipe is a combo. Prickly cactus balls
get tossed up too: chop one and it costs points. One minute per round.

## Mini Golf

Six little holes seen from above, with walls to go round and sliding gates. **Hold your hands
together low** like a putter, **lean** left or right to turn the aim arrow, **swing back** (further
back hits harder) and **swing through** to putt. A hole in one is 500, a birdie 300, par 200.
Rookies play four holes with a bigger cup and the aim nudged toward it.

| Hoop Shot | Fruit Chop | Mini Golf |
|---|---|---|
| ![hoops](docs/screenshots/32_hoops_basket.jpg) | ![fruit](docs/screenshots/33_fruit_chop.jpg) | ![golf](docs/screenshots/34_golf_backswing.jpg) |

## Settings for each game

Every game lets you pick its **Difficulty** (`Rookie`, `All-Star`, `Pro`) — and gameplay **Mode**
where available — right on its start screen by hovering your hand or tapping, before raising both
hands to start. The gear (top right) opens full settings, including **Wide lens (0.5x rear / 0.7x
front)** (on by default so players standing closer to the TV stay fully in view), **Dance Party!
music** (local MP3/M4A picker or background app), mirror, sound, and the camera window.

## Batter Up!

Batter Up! offers **4 modes** selectable right on the start screen (each with its own high scores):

- **Classic** — Full baseball rules (balls, strikes, walks, 3 outs, runners on base, bonus stars).
- **HR Derby** — 10 grooved strike pitches with juiced power, longest home run tracking (ft), HR streaks, and a **2× Golden Money Ball** on pitch 10.
- **Target Blitz** — 12 pitches with 6 floating targets across the outfield and a consecutive-pitch target combo multiplier.
- **Heat Streak** — Survival pitch machine with 3 lives: every hit increases pitch speed and unlocks breaking balls, with a glowing **2× Fireball** every 4th hit!

A cartoon kid stands in the batter's box, beside the plate (on the left for a right-hander, on
the right for a lefty: the stance is right-handed unless **Left-handed batter** is switched on in
Batter Up!'s settings), and swings when you swing: your hands
crossing in front of your body is the bat crossing the plate, and how high you hold them is how
high the bat goes. Tracking is smoothed with a One Euro filter, so the batter stands still when
you do and still keeps up with a fast swing.

The pitcher mixes four pitches, named on screen with their speed:

| Pitch | Speed | Movement |
|---|---|---|
| Fastball | fastest | straight, with a little rise |
| Slider | fast | breaks sideways late, right at the plate |
| Curveball | slower | big drop and a bend away from the batter |
| Slowball | slowest | a floater that comes in late |

It plays like real baseball: pitches outside the zone that you let go are **balls** (four is a
**walk**), and called strikes, misses and fouls are **strikes** (a foul can't be strike three).
Three strikes and you're out, three outs and the turn is over (or after 12 batters, so a hot
streak ends). Seven fielders chase every ball in play: fly balls they reach are caught, ground
balls they get to in time are thrown to first. Everything else is a hit, and runners move around
the bases.

Scoring: single 100, double 200, triple 300, home run 400, plus **500 for every run** that
crosses the plate. Bonus stars float over the outfield, worth 50 to 300 (golden stars are 300):
hit a ball through one to collect it. The scoreboard at the top shows the score and runs, balls,
strikes and outs, the runners on base and the pitch that's coming.

**Two players**: turn on *Two players* in settings to take turns at bat. When player 1 has three
outs, player 2 steps up (raise both hands when ready) and the game ends with the winner.

| Difficulty | Ages | Pitches | To connect |
|---|---|---|---|
| Rookie | 5-7 | fastballs and slowballs, nearly all strikes | timing only (±0.3 s); a closing ring shows when to swing |
| All-Star | 8-10 | adds curveballs, 3 in 4 are strikes | timing (±0.2 s) **and** the bat's height must meet the ball |
| Pro | 11+ | all four pitches, more balls to lay off | tighter timing (±0.14 s) and height, no ring, quicker fielders |

## Game art

The cartoon art in `app/src/main/assets/art/` was generated with Arcads (Nano Banana) in two
rounds. Sprites are transparent PNGs, palette-compressed with libimagequant; backdrops are 16:9
JPEGs at 2560x1440 (about 11 MB in all). To add or replace art, put full-size PNGs in a folder and run
`python3 tools/art/import_art.py <folder> [names...]`, which sizes and compresses them. Delete a
file and the game goes back to drawing that piece in code. Each screen frees its pictures when
you leave it, so only one screen's art is in memory at a time.

| file | where |
|---|---|
| `logo_openplay`, `bg_home`, `tile_*` (one per game), `hand_cursor` | home screen and hand cursor |
| `trophy`, `medal` | every game's end screen (the medal for a new high score) |
| `pitcher`, `fielder`, `target_50`, `target_100`, `target_200`, `target_300` | Batter Up! |
| `bg_idol`, `bg_river`, `bg_climb`, `idol_base`, `idol_legs`, `idol_body`, `idol_arms`, `idol_head`, `idol_full`, `gem`, `rock`, `log`, `raft`, `croc`, `handhold` | Temple Quest (`bg_climb` scrolls, mirrored to tile) |
| `bg_meadow` | Bubble Pop |
| `bg_gym`, `basketball`, `hoop` | Hoop Shot |
| `bg_fruit`, `fruit_melon`, `fruit_orange`, `fruit_apple`, `fruit_lemon`, `fruit_golden`, `cactus_ball`, `fruit_<kind>_half` (optional) | Fruit Chop |
| `bg_golf`, `golf_flag` | Mini Golf |

The launcher icon (`res/mipmap-*/ic_launcher_art.png`, an adaptive icon) and
`docs/play_store_icon_512.png` are cut from the generated `app_icon.png`.

Moving scenes (the ballpark, river, cliff and corridor) keep their animated shader backdrops,
so the player can still see themselves move.

## The camera window

A small live view of the camera sits in the bottom-left corner, with the skeleton the tracker
sees drawn on top, so players (and parents) can tell at a glance whether tracking works. Its
frame is green when the player is well placed and amber with a tip when not:

- **"Too close! Take a few steps back"** when the head or feet are cut off,
- **"Too far! Come a little closer"** when the body is small in the picture,
- **"Move this way"** with an arrow when they're off to one side,
- **"Step in front of the camera"** when nobody is seen.

The tip shows in the middle of the title screen and above the window during play. The advice
only changes after holding for half a second, so it doesn't flicker. It can be turned off in
settings (*Camera window with tips*).

![off to the side](docs/screenshots/02b_off_to_the_side.jpg)

## Setup

1. Install the APK on an Android 8+ phone (from the latest **Build APK** workflow run's artifacts
   for now).
2. Put the game on the TV, either way works:
   - **Screen mirroring**: Screen Cast / Smart View / Screen Mirroring to the TV or a Chromecast.
   - **Second screen**: an HDMI (USB-C) adapter, or a wireless display Android presents to. The
     game then plays on the TV and the phone becomes the remote (tap it to start).
3. Prop the phone below or beside the TV, camera facing the room, 2-3 m (7-10 ft) from the
   player, so the whole body is in view. The front camera is the default; the back camera can be
   picked in settings (the gear, top right).
4. Raise both hands to start. No camera? Drag a finger across the screen to swing.

## Project layout

```
core/   Plain Kotlin, no Android: builds and tests on any JVM
  engine/   GameEngine (frame loop + input), settings, touch input
  pose/     BodyPose, PoseSmoother (One Euro), BodyMapper (pose -> screen), SwingDetector, PoseCoach (where to stand)
  three/    Vec3, Camera3D (projection shared with the ray-traced shaders)
  games/    Screen, HomeScreen (hand-cursor menu), CameraGame (attract -> countdown -> play -> game over),
            baseball/, temple/, bubbles/
  gl/       GLES 3.0 facade (from PhantomFloor), sprites, text
  audio/    Real-time synthesizer and sound effects (from PhantomFloor), crowd ambience
app/    Android: CameraX + ML Kit pose, GLSurfaceView, TV presentation, settings, AudioTrack
  src/main/assets/shaders/   ballpark.frag, temple.frag, meadow.frag, menu.frag, shape.frag, ...
tools/render/replay.js       Replays recorded GL calls in headless Chromium -> PNG
```

## Building and testing

```bash
./gradlew :core:test assembleDebug        # game tests + the APK (needs the Android SDK)
CORE_ONLY=1 ./gradlew :core:test          # just the game, on any machine with a JDK
```

The core tests include bot playtests: a scripted batter feeds ML Kit-style poses (at camera
frame rate, with realistic latency) through the real engine and plays whole games at every
difficulty. To render screenshots of a bot's game with the real shaders:

```bash
./gradlew :core:test --tests '*RenderFrames*' -Drender.out=$PWD/render-out
npm install --no-save playwright && npx playwright install chromium
node tools/render/replay.js render-out render-out/png
```

CI (`.github/workflows/build.yml`) does all of this on every push and uploads the APK and the
screenshots.

## More game ideas for 5-12 year olds

The engine (pose -> batter, swing/gesture detection, 3D projection, ray-traced backgrounds) is
built to host more games. Good next candidates:

- **Goalie**: dive and stretch to block soccer shots (hands and body as the save area).
- **Jump the Rope / Hurdles**: jump detection from hip height; a runner on a track.
- **Mirror Dance / Freeze Dance**: match the pose on screen, freeze when the music stops.
- **Wall Dodge (Hole in the Wall)**: fit your body through the cut-out in an approaching wall.
- **Simon Says / Body Spelling**: follow body-shape prompts; letters and numbers for early readers.
- **Tennis / Ping-pong**: rallies against a friendly robot, reusing the bat swing.
