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

## The first game: Batter Up!

A cartoon kid stands in the batter's box, beside the plate (on the left for a right-hander, on
the right for a lefty, picked up from which way you swing), and swings when you swing: your hands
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
  games/    CameraGame (attract -> countdown -> play -> game over), baseball/
  gl/       GLES 3.0 facade (from PhantomFloor), sprites, text
  audio/    Real-time synthesizer and sound effects (from PhantomFloor), crowd ambience
app/    Android: CameraX + ML Kit pose, GLSurfaceView, TV presentation, settings, AudioTrack
  src/main/assets/shaders/   ballpark.frag (sky, stands, crowd, fence, diamond), shape.frag, ...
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
- **Bubble Pop / Fruit Ninja-style slicing**: swipe hands through floating objects; great for the
  youngest players.
- **Jump the Rope / Hurdles**: jump detection from hip height; a runner on a track.
- **Hoops**: a basketball shooting motion; arc and power from the arm.
- **Mirror Dance / Freeze Dance**: match the pose on screen, freeze when the music stops.
- **Wall Dodge (Hole in the Wall)**: fit your body through the cut-out in an approaching wall.
- **Simon Says / Body Spelling**: follow body-shape prompts; letters and numbers for early readers.
- **Tennis / Ping-pong**: rallies against a friendly robot, reusing the bat swing.
