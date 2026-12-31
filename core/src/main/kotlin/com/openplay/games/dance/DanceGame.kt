package com.openplay.games.dance

import com.openplay.audio.Sfx
import com.openplay.audio.Wave
import com.openplay.engine.Difficulty
import com.openplay.engine.GameSettings
import com.openplay.engine.ScoreStore
import com.openplay.games.CameraGame
import com.openplay.games.Shapes
import com.openplay.gl.GlProgram
import com.openplay.gl.GlResources
import com.openplay.pose.BodyMapper
import com.openplay.pose.Joint
import com.openplay.util.approach
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Dance Party!: a cartoon dance coach grooves to a beat-synced pop song on stage, striking
 * clear dance moves every bar while the player mirrors their moves in front of the camera.
 *
 * Matching a move fills the player's spotlight meter and scores Perfect, Great, or Good with
 * streak bonuses. All 108 moves keep arms uncrossed so the hands-free X-arms exit gesture
 * never false-triggers while dancing.
 */
class DanceGame(settings: GameSettings, scores: ScoreStore) :
    CameraGame("dance", "Dance Party!", settings, scores) {

    /** Selectable songs (3 party hits + My Music + 10 kids nursery-rhyme remixes) on Dance Party!'s start screen & Settings. */
    enum class Song(val id: String, val label: String, val bpm: Float, val assetPath: String?) {
        DISCO("disco", "Nu-Disco Pop", 128f, "music/dance_disco.ogg"),
        FUNKY("funky", "K-Pop Bounce", 134f, "music/dance_funky.ogg"),
        ELECTRO("electro", "Electro Party", 144f, "music/dance_electro.ogg"),
        CUSTOM("custom", "My Music", 116f, null),
        KIDS_TWINKLE("kids_twinkle_trap", "Twinkle Trap", 130f, "music/kids_twinkle_trap.ogg"),
        KIDS_WHEELS("kids_wheels_boombap", "Wheels On The Beat", 112f, "music/kids_wheels_boombap.ogg"),
        KIDS_HUMPTY("kids_humpty_westcoast", "Humpty Bounce", 106f, "music/kids_humpty_westcoast.ogg"),
        KIDS_MCDONALD("kids_mcdonald_pop", "Old Mac Pop", 126f, "music/kids_mcdonald_pop.ogg"),
        KIDS_SPIDER("kids_spider_hiphop", "Itsy Bitsy Flow", 118f, "music/kids_spider_hiphop.ogg"),
        KIDS_BAA("kids_baa_disco", "Baa Baa Disco", 124f, "music/kids_baa_disco.ogg"),
        KIDS_HICKORY("kids_hickory_house", "Hickory House", 122f, "music/kids_hickory_house.ogg"),
        KIDS_ROW("kids_row_afrobeats", "Row Row Bounce", 114f, "music/kids_row_afrobeats.ogg"),
        KIDS_JACK("kids_jack_funk", "Jack & Jill Funk", 120f, "music/kids_jack_funk.ogg"),
        KIDS_LAMB("kids_lamb_club", "Mary's Dance Jam", 132f, "music/kids_lamb_club.ogg"),
    }

    val song: Song
        get() = Song.entries.firstOrNull { it.id == selectedModeId } ?: Song.DISCO

    override val startModes = Song.entries.map { ModeOption(it.id, it.label) }

    override val howToPlay: String
        get() = when (song) {
            Song.CUSTOM -> {
                val picked = settings.customSongName?.takeIf { it.isNotBlank() }
                if (picked != null) {
                    "Playing: $picked — live beat & tempo gauges!\nWatch the coach and match each move to the beat!"
                } else {
                    "Play Spotify / YouTube Music aloud — the mic picks up the beat & BPM!\nWatch the Tempo & Beat gauges and match every move!"
                }
            }
            else -> "Watch the dance coach groove to ${song.label}\nand match each move before the beat finishes!"
        }
    override val modeSectionLabel = "Music track"
    override val difficultyHelp = "Tunes song tempo, routine length & move match accuracy."
    override val bestPosition = "Stand centered 2-3 m back, facing the TV,\nwith your whole body in view and room to groove!"
    override val tagline = "Match moves to the music"

    /**
     * One choreographed dance move. Target coach arm positions are in torso-lengths relative to
     * the coach's shoulder midpoint (screen-left is -x, screen-right is +x, up is +y).
     */
    enum class Move(
        val label: String,
        val cue: String,
        val leX: Float, val leY: Float, val lwX: Float, val lwY: Float,
        val reX: Float, val reY: Float, val rwX: Float, val rwY: Float,
        val lean: Float = 0f,
        val duck: Float = 0f,
    ) {
        HANDS_UP(
            "HANDS UP!", "Both hands high!",
            -0.46f, 0.36f, -0.38f, 0.88f,
            0.46f, 0.36f, 0.38f, 0.88f,
        ),
        T_POSE(
            "AIRPLANE!", "Stretch both arms wide!",
            -0.62f, 0.02f, -1.12f, 0.06f,
            0.62f, 0.02f, 1.12f, 0.06f,
        ),
        LEFT_HIGH(
            "REACH LEFT!", "Left arm up, right down!",
            -0.44f, 0.38f, -0.34f, 0.92f,
            0.45f, -0.36f, 0.42f, -0.78f,
            lean = -0.06f,
        ),
        RIGHT_HIGH(
            "REACH RIGHT!", "Right arm up, left down!",
            -0.45f, -0.36f, -0.42f, -0.78f,
            0.44f, 0.38f, 0.34f, 0.92f,
            lean = 0.06f,
        ),
        FLEX(
            "SUPER FLEX!", "Elbows wide, hands up!",
            -0.68f, -0.02f, -0.68f, 0.56f,
            0.68f, -0.02f, 0.68f, 0.56f,
        ),
        DISCO_RIGHT(
            "DISCO RIGHT!", "Point high right!",
            -0.52f, -0.38f, -0.26f, -0.78f,
            0.58f, 0.34f, 0.96f, 0.82f,
            lean = 0.1f,
        ),
        DISCO_LEFT(
            "DISCO LEFT!", "Point high left!",
            -0.58f, 0.34f, -0.96f, 0.82f,
            0.52f, -0.38f, 0.26f, -0.78f,
            lean = -0.1f,
        ),
        GROOVE_LOW(
            "DROP LOW!", "Bend knees and groove!",
            -0.6f, -0.18f, -0.92f, -0.08f,
            0.6f, -0.18f, 0.92f, -0.08f,
            duck = 0.28f,
        ),

        // --- 1. Sky & Celebration (10) ---
        STAR_BURST("STAR BURST!", "Wide high star shape!", -0.56f, 0.30f, -0.96f, 0.78f, 0.56f, 0.30f, 0.96f, 0.78f),
        ROCKET_LAUNCH("ROCKET LAUNCH!", "Arms straight overhead!", -0.34f, 0.42f, -0.20f, 0.98f, 0.34f, 0.42f, 0.20f, 0.98f),
        RAINBOW_ARCH("RAINBOW ARCH!", "Curve both arms above!", -0.60f, 0.26f, -0.44f, 0.80f, 0.60f, 0.26f, 0.44f, 0.80f),
        VICTORY_V("VICTORY V!", "Big bright V up high!", -0.52f, 0.34f, -0.80f, 0.88f, 0.52f, 0.34f, 0.80f, 0.88f),
        SUN_SALUTE("SUN SALUTE!", "Lift wide to the sun!", -0.68f, 0.22f, -0.98f, 0.56f, 0.68f, 0.22f, 0.98f, 0.56f),
        CROWN_WAVE("CROWN WAVE!", "Hands high near crown!", -0.58f, 0.36f, -0.24f, 0.72f, 0.58f, 0.36f, 0.24f, 0.72f),
        TOUCH_THE_CLOUDS("CLOUD REACH!", "Lean and reach up!", -0.42f, 0.42f, -0.30f, 0.96f, 0.48f, 0.28f, 0.58f, 0.72f, lean = -0.05f),
        GOAL_CHEER("GOAL CHEER!", "Double fist pump up!", -0.50f, 0.28f, -0.62f, 0.82f, 0.50f, 0.28f, 0.62f, 0.82f),
        CONFETTI_TOSS("CONFETTI TOSS!", "Toss confetti outward!", -0.62f, 0.20f, -1.04f, 0.48f, 0.62f, 0.20f, 1.04f, 0.48f),
        BALLOON_FLOAT("BALLOON FLOAT!", "Soft airy high arms!", -0.66f, 0.30f, -0.70f, 0.74f, 0.66f, 0.30f, 0.70f, 0.74f, lean = 0.04f),

        // --- 2. Disco & Funk (10) ---
        SATURDAY_LEFT("NIGHT FEVER L!", "Point high left, hip out!", -0.54f, 0.36f, -0.82f, 0.90f, 0.52f, -0.28f, 0.34f, -0.54f, lean = -0.09f),
        SATURDAY_RIGHT("NIGHT FEVER R!", "Point high right, hip out!", -0.52f, -0.28f, -0.34f, -0.54f, 0.54f, 0.36f, 0.82f, 0.90f, lean = 0.09f),
        POINT_UP_WIDE("DISCO SKY!", "Point both out and up!", -0.66f, 0.14f, -1.08f, 0.42f, 0.66f, 0.14f, 1.08f, 0.42f),
        FUNK_CHICKEN("FUNKY CHICKEN!", "Flap elbows out wide!", -0.74f, -0.04f, -0.44f, -0.24f, 0.74f, -0.04f, 0.44f, -0.24f, duck = 0.08f),
        DISCO_STANCE("DISCO STANCE!", "One wide, one pointing!", -0.62f, 0.04f, -1.10f, 0.08f, 0.56f, 0.32f, 0.90f, 0.78f, lean = 0.06f),
        BOOGIE_TILT_L("BOOGIE TILT L!", "Tilt left, arms high-low!", -0.62f, 0.24f, -1.04f, 0.62f, 0.62f, -0.22f, 0.98f, -0.10f, lean = -0.10f, duck = 0.05f),
        BOOGIE_TILT_R("BOOGIE TILT R!", "Tilt right, arms high-low!", -0.62f, -0.22f, -0.98f, -0.10f, 0.62f, 0.24f, 1.04f, 0.62f, lean = 0.10f, duck = 0.05f),
        HUSTLE_LOW("THE HUSTLE!", "Drop low, palms wide!", -0.64f, -0.14f, -1.02f, 0.12f, 0.64f, -0.14f, 1.02f, 0.12f, duck = 0.22f),
        ROLLER_SKATE_L("SKATE LEFT!", "Glide left, swing arms!", -0.62f, 0.08f, -0.96f, 0.28f, 0.58f, -0.18f, 0.92f, -0.26f, lean = -0.10f, duck = 0.10f),
        ROLLER_SKATE_R("SKATE RIGHT!", "Glide right, swing arms!", -0.58f, -0.18f, -0.92f, -0.26f, 0.62f, 0.08f, 0.96f, 0.28f, lean = 0.10f, duck = 0.10f),

        // --- 3. Hip-Hop & Street (10) ---
        BB_FREEZE_L("FREEZE LEFT!", "Left up high, right bent!", -0.56f, 0.34f, -0.88f, 0.84f, 0.68f, -0.06f, 0.42f, 0.14f, lean = -0.08f, duck = 0.12f),
        BB_FREEZE_R("FREEZE RIGHT!", "Right up high, left bent!", -0.68f, -0.06f, -0.42f, 0.14f, 0.56f, 0.34f, 0.88f, 0.84f, lean = 0.08f, duck = 0.12f),
        MIC_DROP_L("MIC DROP L!", "Drop left low, right up!", -0.56f, -0.26f, -0.82f, -0.46f, 0.62f, 0.22f, 0.78f, 0.64f, lean = -0.06f, duck = 0.08f),
        MIC_DROP_R("MIC DROP R!", "Drop right low, left up!", -0.62f, 0.22f, -0.78f, 0.64f, 0.56f, -0.26f, 0.82f, -0.46f, lean = 0.06f, duck = 0.08f),
        ROOF_RAISER("RAISE THE ROOF!", "Push flat palms up!", -0.62f, 0.12f, -0.58f, 0.64f, 0.62f, 0.12f, 0.58f, 0.64f),
        TWO_STEP_L("TWO-STEP L!", "Lean left, hands chest!", -0.60f, -0.04f, -0.44f, 0.22f, 0.64f, 0.04f, 0.94f, 0.24f, lean = -0.09f, duck = 0.06f),
        TWO_STEP_R("TWO-STEP R!", "Lean right, hands chest!", -0.64f, 0.04f, -0.94f, 0.24f, 0.60f, -0.04f, 0.44f, 0.22f, lean = 0.09f, duck = 0.06f),
        SWAGGER_LEAN_L("SWAGGER LEAN L!", "Lean back left, arm out!", -0.64f, 0.16f, -1.04f, 0.36f, 0.54f, -0.10f, 0.40f, 0.18f, lean = -0.12f, duck = 0.08f),
        SWAGGER_LEAN_R("SWAGGER LEAN R!", "Lean back right, arm out!", -0.54f, -0.10f, -0.40f, 0.18f, 0.64f, 0.16f, 1.04f, 0.36f, lean = 0.12f, duck = 0.08f),
        BOOM_BOX("BOOM BOX!", "Hold shoulder boom box!", -0.70f, 0.04f, -0.60f, 0.48f, 0.56f, 0.16f, 0.34f, 0.54f, lean = 0.06f, duck = 0.04f),

        // --- 4. Robot & Sci-Fi (10) ---
        ROBOT_90_L("ROBOT LEFT!", "90-degree left up, right flat!", -0.64f, 0.00f, -0.64f, 0.52f, 0.62f, -0.02f, 1.08f, -0.02f),
        ROBOT_90_R("ROBOT RIGHT!", "90-degree right up, left flat!", -0.62f, -0.02f, -1.08f, -0.02f, 0.64f, 0.00f, 0.64f, 0.52f),
        LASER_BEAM_L("LASER LEFT!", "Blast twin lasers left!", -0.62f, 0.10f, -1.10f, 0.22f, 0.50f, 0.06f, 0.28f, 0.26f, lean = -0.08f),
        LASER_BEAM_R("LASER RIGHT!", "Blast twin lasers right!", -0.50f, 0.06f, -0.28f, 0.26f, 0.62f, 0.10f, 1.10f, 0.22f, lean = 0.08f),
        ALIEN_ANTENNA("ALIEN ANTENNA!", "Make glowing antennas!", -0.52f, 0.32f, -0.28f, 0.86f, 0.52f, 0.32f, 0.28f, 0.86f),
        ANDROID_BOX("ANDROID BOX!", "Square robot forearms!", -0.62f, -0.10f, -0.62f, 0.38f, 0.62f, -0.10f, 0.62f, 0.38f),
        CYBER_SALUTE("CYBER SALUTE!", "Sharp salute up high!", -0.54f, 0.22f, -0.22f, 0.52f, 0.62f, -0.20f, 0.88f, -0.34f),
        ZERO_G_DRIFT("ZERO-G DRIFT!", "Float arms gently wide!", -0.68f, 0.18f, -1.04f, 0.32f, 0.68f, -0.10f, 1.04f, 0.06f, lean = -0.07f),
        MECHA_POWER("MECHA POWER!", "Wide armored power pose!", -0.74f, -0.12f, -0.96f, 0.26f, 0.74f, -0.12f, 0.96f, 0.26f, duck = 0.16f),
        JETPACK_BOOST("JETPACK BOOST!", "Press jetpack arms back!", -0.60f, -0.12f, -0.98f, -0.36f, 0.60f, -0.12f, 0.98f, -0.36f, duck = 0.14f),

        // --- 5. Sports & Action (10) ---
        HEISMAN_L("HEISMAN L!", "Stiff arm left, tuck right!", -0.62f, 0.04f, -1.12f, 0.02f, 0.58f, -0.08f, 0.34f, 0.16f, lean = -0.08f, duck = 0.06f),
        HEISMAN_R("HEISMAN R!", "Stiff arm right, tuck left!", -0.58f, -0.08f, -0.34f, 0.16f, 0.62f, 0.04f, 1.12f, 0.02f, lean = 0.08f, duck = 0.06f),
        HOME_RUN_L("HOME RUN L!", "Big swing high left!", -0.60f, 0.26f, -0.94f, 0.72f, 0.52f, 0.16f, 0.26f, 0.56f, lean = -0.10f),
        HOME_RUN_R("HOME RUN R!", "Big swing high right!", -0.52f, 0.16f, -0.26f, 0.56f, 0.60f, 0.26f, 0.94f, 0.72f, lean = 0.10f),
        SLAM_DUNK("SLAM DUNK!", "Sky-high slam dunk!", -0.44f, 0.40f, -0.28f, 0.96f, 0.58f, 0.14f, 0.88f, 0.52f, lean = 0.05f),
        KARATE_CHOP_L("KARATE LEFT!", "Sharp chop out left!", -0.62f, 0.12f, -1.10f, 0.16f, 0.58f, 0.04f, 0.38f, 0.28f, lean = -0.06f, duck = 0.12f),
        KARATE_CHOP_R("KARATE RIGHT!", "Sharp chop out right!", -0.58f, 0.04f, -0.38f, 0.28f, 0.62f, 0.12f, 1.10f, 0.16f, lean = 0.06f, duck = 0.12f),
        SURF_RIDE_L("SURF LEFT!", "Balance on the wave!", -0.64f, 0.08f, -1.08f, 0.22f, 0.64f, -0.16f, 1.04f, -0.18f, lean = -0.09f, duck = 0.16f),
        SURF_RIDE_R("SURF RIGHT!", "Carve the big wave!", -0.64f, -0.16f, -1.04f, -0.18f, 0.64f, 0.08f, 1.08f, 0.22f, lean = 0.09f, duck = 0.16f),
        GOALKEEPER("GOALKEEPER!", "Ready block stance!", -0.70f, -0.04f, -1.04f, 0.28f, 0.70f, -0.04f, 1.04f, 0.28f, duck = 0.22f),

        // --- 6. Animals & Silly (10) ---
        PENGUIN_WADDLE("PENGUIN!", "Flap flippers out wide!", -0.62f, -0.22f, -0.96f, -0.34f, 0.62f, -0.22f, 0.96f, -0.34f, lean = 0.07f, duck = 0.06f),
        EAGLE_SOAR("EAGLE SOAR!", "Soar giant eagle wings!", -0.64f, 0.18f, -1.12f, 0.38f, 0.64f, 0.18f, 1.12f, 0.38f),
        T_REX_STOMP("T-REX STOMP!", "Tiny dino paws up!", -0.52f, -0.08f, -0.30f, 0.12f, 0.52f, -0.08f, 0.30f, 0.12f, duck = 0.18f),
        FROG_HOP("FROG HOP!", "Squat low, knees wide!", -0.66f, -0.16f, -0.82f, 0.16f, 0.66f, -0.16f, 0.82f, 0.16f, duck = 0.28f),
        MONKEY_BOUNCE("MONKEY!", "Silly arms curved high!", -0.68f, 0.14f, -0.46f, 0.62f, 0.68f, 0.14f, 0.46f, 0.62f, lean = 0.05f, duck = 0.12f),
        CRAB_WALK("CRAB WALK!", "Pinch claws low & wide!", -0.72f, -0.14f, -0.86f, 0.28f, 0.72f, -0.14f, 0.86f, 0.28f, duck = 0.24f),
        FLAMINGO_L("FLAMINGO L!", "Graceful lean left!", -0.58f, 0.30f, -0.96f, 0.56f, 0.58f, -0.08f, 0.98f, 0.06f, lean = -0.10f),
        FLAMINGO_R("FLAMINGO R!", "Graceful lean right!", -0.58f, -0.08f, -0.98f, 0.06f, 0.58f, 0.30f, 0.96f, 0.56f, lean = 0.10f),
        GORILLA_FLEX("GORILLA!", "Big chest flex low!", -0.76f, -0.04f, -0.42f, 0.36f, 0.76f, -0.04f, 0.42f, 0.36f, duck = 0.16f),
        CAT_PAWS("CAT PAWS!", "Cute paws by cheeks!", -0.56f, 0.04f, -0.30f, 0.46f, 0.56f, 0.04f, 0.30f, 0.46f, lean = 0.04f, duck = 0.04f),

        // --- 7. Ballet & Graceful (10) ---
        BALLET_CROWN("BALLET CROWN!", "High curved fifth pose!", -0.54f, 0.34f, -0.18f, 0.78f, 0.54f, 0.34f, 0.18f, 0.78f),
        FIRST_POSITION("FIRST POSE!", "Curved arms out front!", -0.62f, -0.14f, -0.26f, -0.18f, 0.62f, -0.14f, 0.26f, -0.18f, duck = 0.06f),
        SWAN_L("SWAN LEFT!", "Glide swan wings left!", -0.60f, 0.24f, -1.04f, 0.50f, 0.58f, -0.16f, 0.92f, -0.36f, lean = -0.08f),
        SWAN_R("SWAN RIGHT!", "Glide swan wings right!", -0.58f, -0.16f, -0.92f, -0.36f, 0.60f, 0.24f, 1.04f, 0.50f, lean = 0.08f),
        WINDMILL_L("WINDMILL L!", "Diagonal sweep left!", -0.56f, 0.32f, -0.92f, 0.76f, 0.56f, -0.28f, 0.92f, -0.44f, lean = -0.07f),
        WINDMILL_R("WINDMILL R!", "Diagonal sweep right!", -0.56f, -0.28f, -0.92f, -0.44f, 0.56f, 0.32f, 0.92f, 0.76f, lean = 0.07f),
        PIROUETTE_PREP("SPIN PREP!", "One high, one curved!", -0.60f, 0.02f, -0.98f, 0.04f, 0.50f, 0.36f, 0.26f, 0.84f),
        BALLERINA_HIGH("BALLERINA!", "Long elegant high V!", -0.48f, 0.36f, -0.68f, 0.92f, 0.48f, 0.36f, 0.68f, 0.92f),
        CURTSY_DIP("CURTSY DIP!", "Gentle dip, arms wide!", -0.64f, -0.06f, -0.98f, 0.14f, 0.64f, -0.06f, 0.98f, 0.14f, lean = 0.04f, duck = 0.20f),
        STARLIGHT_SWAY("STARLIGHT!", "Sway both arcs high!", -0.54f, 0.32f, -0.26f, 0.84f, 0.60f, 0.24f, 0.96f, 0.58f, lean = 0.06f),

        // --- 8. Music & Instruments (10) ---
        AIR_GUITAR_L("AIR GUITAR L!", "Shred guitar to left!", -0.62f, 0.02f, -0.98f, 0.18f, 0.52f, -0.18f, 0.26f, -0.06f, lean = -0.08f, duck = 0.10f),
        AIR_GUITAR_R("AIR GUITAR R!", "Shred guitar to right!", -0.52f, -0.18f, -0.26f, -0.06f, 0.62f, 0.02f, 0.98f, 0.18f, lean = 0.08f, duck = 0.10f),
        DRUM_SOLO("DRUM SOLO!", "Sticks up & rock out!", -0.62f, 0.04f, -0.46f, 0.50f, 0.62f, 0.04f, 0.46f, 0.50f, duck = 0.10f),
        DJ_SCRATCH_L("DJ SCRATCH L!", "Headphone left, spin!", -0.56f, 0.18f, -0.28f, 0.54f, 0.58f, -0.14f, 0.86f, -0.12f, lean = -0.05f, duck = 0.08f),
        DJ_SCRATCH_R("DJ SCRATCH R!", "Headphone right, spin!", -0.58f, -0.14f, -0.86f, -0.12f, 0.56f, 0.18f, 0.28f, 0.54f, lean = 0.05f, duck = 0.08f),
        CONDUCTOR_HIGH("CONDUCTOR!", "Sweep the orchestra!", -0.62f, 0.18f, -0.82f, 0.68f, 0.62f, 0.18f, 0.82f, 0.68f),
        SAX_SWAY("SAX SWAY!", "Lean back & groove!", -0.54f, 0.00f, -0.24f, 0.34f, 0.54f, -0.16f, 0.22f, -0.02f, lean = 0.08f, duck = 0.06f),
        PIANO_JAM("PIANO JAM!", "Jam invisible keys!", -0.62f, -0.12f, -0.54f, -0.04f, 0.62f, -0.12f, 0.54f, -0.04f, duck = 0.14f),
        TAMBOURINE_L("TAMBOURINE L!", "Shake high left!", -0.54f, 0.34f, -0.88f, 0.78f, 0.60f, 0.00f, 0.44f, 0.24f, lean = -0.05f),
        TAMBOURINE_R("TAMBOURINE R!", "Shake high right!", -0.60f, 0.00f, -0.44f, 0.24f, 0.54f, 0.34f, 0.88f, 0.78f, lean = 0.05f),

        // --- 9. Adventure & Heroes (10) ---
        SUPERHERO_LAND("SUPERHERO!", "Hands on hips, tall!", -0.72f, -0.10f, -0.44f, -0.32f, 0.72f, -0.10f, 0.44f, -0.32f),
        CAPE_FLOURISH("CAPE SPIN!", "Sweep your hero cape!", -0.66f, 0.10f, -1.10f, 0.26f, 0.60f, -0.22f, 0.96f, -0.30f, lean = -0.08f),
        NINJA_STANCE("NINJA POSE!", "Low sleek ninja guard!", -0.64f, -0.06f, -0.96f, 0.24f, 0.60f, -0.12f, 0.40f, 0.18f, lean = -0.08f, duck = 0.20f),
        PIRATE_AHOY("PIRATE AHOY!", "Salute & spyglass!", -0.56f, 0.24f, -0.26f, 0.58f, 0.68f, -0.06f, 0.48f, -0.28f, lean = 0.04f),
        WIZARD_CAST("WIZARD CAST!", "Cast sparkling magic!", -0.62f, 0.18f, -0.96f, 0.52f, 0.64f, 0.06f, 1.06f, 0.20f, lean = 0.06f),
        ASTRONAUT_WAVE("ASTRONAUT!", "Big moon wave up!", -0.54f, 0.34f, -0.92f, 0.68f, 0.56f, -0.10f, 0.90f, -0.12f, lean = -0.06f),
        FIREFIGHTER_CLIMB("LADDER CLIMB!", "One high, one chest!", -0.48f, 0.36f, -0.38f, 0.88f, 0.58f, -0.04f, 0.40f, 0.26f),
        SPEED_SKATER_L("SPEED SKATE L!", "Low swoop to left!", -0.64f, -0.08f, -1.04f, 0.04f, 0.60f, -0.20f, 0.98f, -0.36f, lean = -0.10f, duck = 0.22f),
        SPEED_SKATER_R("SPEED SKATE R!", "Low swoop to right!", -0.60f, -0.20f, -0.98f, -0.36f, 0.64f, -0.08f, 1.04f, 0.04f, lean = 0.10f, duck = 0.22f),
        MOUNTAIN_PEAK("PEAK POSE!", "Steeple hands up high!", -0.50f, 0.36f, -0.16f, 0.92f, 0.50f, 0.36f, 0.16f, 0.92f),

        // --- 10. Groove, Bounce & Low (10) ---
        SQUAT_WAVE("SQUAT WAVE!", "Drop low & wave high!", -0.56f, 0.26f, -0.78f, 0.64f, 0.56f, 0.26f, 0.78f, 0.64f, duck = 0.26f),
        KICK_OUT_L("SIDE KICK L!", "Balance & reach left!", -0.66f, 0.06f, -1.08f, 0.18f, 0.58f, 0.20f, 0.92f, 0.52f, lean = -0.09f, duck = 0.04f),
        KICK_OUT_R("SIDE KICK R!", "Balance & reach right!", -0.58f, 0.20f, -0.92f, 0.52f, 0.66f, 0.06f, 1.08f, 0.18f, lean = 0.09f, duck = 0.04f),
        SHOULDER_POP_L("SHOULDER POP L!", "Pop left shoulder high!", -0.64f, 0.14f, -0.44f, 0.54f, 0.58f, -0.16f, 0.86f, -0.24f, lean = -0.09f, duck = 0.06f),
        SHOULDER_POP_R("SHOULDER POP R!", "Pop right shoulder high!", -0.58f, -0.16f, -0.86f, -0.24f, 0.64f, 0.14f, 0.44f, 0.54f, lean = 0.09f, duck = 0.06f),
        LIMBO_LEAN("LIMBO LEAN!", "Lean low, arms wide!", -0.68f, 0.06f, -1.04f, 0.34f, 0.68f, 0.06f, 1.04f, 0.34f, duck = 0.26f),
        STOMP_DROP("STOMP DROP!", "Power squat, fists out!", -0.68f, -0.12f, -0.94f, 0.06f, 0.68f, -0.12f, 0.94f, 0.06f, duck = 0.26f),
        CHOO_CHOO("CHOO CHOO!", "Train wheels bending!", -0.66f, -0.06f, -0.46f, 0.30f, 0.66f, -0.06f, 0.46f, 0.30f, duck = 0.12f),
        SWIM_STROKE_L("SWIM LEFT!", "Front crawl reach left!", -0.48f, 0.34f, -0.78f, 0.78f, 0.62f, -0.10f, 0.98f, 0.00f, lean = -0.08f, duck = 0.06f),
        SWIM_STROKE_R("SWIM RIGHT!", "Front crawl reach right!", -0.62f, -0.10f, -0.98f, 0.00f, 0.48f, 0.34f, 0.78f, 0.78f, lean = 0.08f, duck = 0.06f),
    }

    private class Tuning(
        val bpm: Float,
        val totalMoves: Int,
        val pool: List<Move>,
        val matchThreshold: Float,
        val holdTarget: Float,
    )

    private class MusicNote(var x: Float, var y: Float, var vx: Float, var vy: Float, var age: Float, val r: Float, val g: Float, val b: Float)
    private class RibbonPt(var x: Float, var y: Float, var age: Float, val r: Float, val g: Float, val b: Float)

    private lateinit var stageShader: GlProgram
    private lateinit var tune: Tuning
    private var activeSong = Song.DISCO
    private val fxRng = kotlin.random.Random(108)

    // Routine and rhythm clock.
    val routine = ArrayList<Move>()
    var moveIndex = 0
        private set
    val currentMove: Move
        get() = routine.getOrElse(moveIndex) { Move.HANDS_UP }
    val nextMove: Move?
        get() = routine.getOrNull(moveIndex + 1)

    var matchedMoves = 0
        private set
    var perfectMoves = 0
        private set
    var streak = 0
        private set
    var bestStreak = 0
        private set

    /** Instantaneous pose match quality 0..1 for the current move. */
    var matchNow = 0f
        private set
    /** Progress 0..1 toward locking in the current move. */
    var moveFill = 0f
        private set

    /** Active effective BPM shown on the tempo gauge (tracks live Spotify/mic BPM in My Music mode). */
    var liveBpm = 108f
        private set
    /** True when My Music mode has locked onto a real external song's tempo. */
    var liveBeatLocked = false
        private set
    /** Total live audio beats picked up during the current round (exposed for tests). */
    var liveBeatsDetected = 0
        private set

    private var songTime = 0f
    private var lastStep = -1
    private var beatPulse = 0f
    private var barBeat = 0
    private var moveTime = 0f
    private var matchedSeconds = 0f
    private var lockedIn = false
    private var standShoulderY = Float.NaN
    private var standTorso = 0.25f
    private var touchPulse = 0f

    // Live audio / synth 4-band spectrum levels (bass, midLow, midHigh, treble) for shader + DJ deck.
    private val eqBands = FloatArray(4)
    private var lastAudioBeatCount = 0
    private var audioBeatsInMove = 0

    // Smoothed animated coach pose so transitions between dance moves feel fluid.
    private val coachPos = FloatArray(10) // leX, leY, lwX, lwY, reX, reY, rwX, rwY, lean, duck
    private var previewClock = 0f
    private var previewMove = Move.HANDS_UP
    private val notes = ArrayList<MusicNote>()
    private val handSparkles = ArrayList<RibbonPt>()

    override fun onSurfaceCreated(gl: GlResources) {
        super.onSurfaceCreated(gl)
        stageShader = gl.shaders.program("fullscreen.vert", "dance.frag")
    }

    override fun onPhaseChanged(phase: Phase) {
        val playing = phase == Phase.PLAYING
        val isCustom = activeSong == Song.CUSTOM
        settings.onDancePlayback?.invoke(playing, isCustom)
        settings.onMusicTrack?.invoke(if (playing && !isCustom) activeSong.assetPath else null, playing && !isCustom)
    }

    // --- Round flow -----------------------------------------------------------------------------

    override fun startRound() {
        activeSong = song
        tune = tuningFor(difficulty, activeSong)
        routine.clear()
        var prev: Move? = null
        repeat(tune.totalMoves) {
            val choices = tune.pool.filter { it != prev }
            val pick = choices[rng.nextInt(choices.size)]
            routine += pick
            prev = pick
        }
        moveIndex = 0
        matchedMoves = 0
        perfectMoves = 0
        streak = 0
        bestStreak = 0
        matchNow = 0f
        moveFill = 0f
        songTime = 0f
        lastStep = -1
        beatPulse = 0f
        barBeat = 0
        moveTime = 0f
        matchedSeconds = 0f
        lockedIn = false
        standShoulderY = Float.NaN
        standTorso = 0.25f
        touchPulse = 0f
        liveBpm = tune.bpm
        liveBeatLocked = false
        liveBeatsDetected = 0
        lastAudioBeatCount = frame.input.audioBeat.beatCount
        audioBeatsInMove = 0
        eqBands.fill(0.18f)
        handSparkles.clear()
        snapCoachTo(currentMove)
    }

    private fun tuningFor(d: Difficulty, s: Song = activeSong) = when (d) {
        Difficulty.ROOKIE -> Tuning(
            bpm = s.bpm, totalMoves = 14,
            pool = listOf(
                Move.HANDS_UP, Move.T_POSE, Move.LEFT_HIGH, Move.RIGHT_HIGH, Move.FLEX,
                Move.STAR_BURST, Move.ROCKET_LAUNCH, Move.RAINBOW_ARCH, Move.VICTORY_V, Move.SUN_SALUTE,
                Move.POINT_UP_WIDE, Move.ROOF_RAISER, Move.ROBOT_90_L, Move.ROBOT_90_R, Move.ALIEN_ANTENNA,
                Move.EAGLE_SOAR, Move.PENGUIN_WADDLE, Move.SUPERHERO_LAND, Move.CAT_PAWS, Move.GOAL_CHEER,
                Move.DISCO_RIGHT, Move.DISCO_LEFT, Move.BALLET_CROWN, Move.CONDUCTOR_HIGH, Move.CHOO_CHOO,
            ),
            matchThreshold = 0.55f, holdTarget = 0.42f,
        )
        Difficulty.ALL_STAR -> Tuning(
            bpm = s.bpm, totalMoves = 18,
            pool = Move.entries,
            matchThreshold = 0.62f, holdTarget = 0.50f,
        )
        Difficulty.PRO -> Tuning(
            bpm = s.bpm, totalMoves = 22,
            pool = Move.entries,
            matchThreshold = 0.68f, holdTarget = 0.56f,
        )
    }

    override fun statusText() = "Move ${minOf(moveIndex + 1, routine.size.coerceAtLeast(1))}/${routine.size.coerceAtLeast(1)}"

    override fun updateAlways(dt: Float) {
        if (!::tune.isInitialized) tune = tuningFor(difficulty, song)
        val body = frame.input.body
        body.anchorOffsetX = aspect * 0.215f
        body.anchorY = 0.27f
        body.torsoOnScreen = 0.225f

        beatPulse = (beatPulse - dt * 3.8f).coerceAtLeast(0f)
        touchPulse = (touchPulse - dt).coerceAtLeast(0f)

        // Smooth decay of EQ bands; idle concert shimmer on title screen.
        val idle = if (phase != Phase.PLAYING) 0.24f else 0.08f
        for (i in 0 until 4) {
            val target = idle + if (phase != Phase.PLAYING) 0.14f * (0.5f + 0.5f * sin(frame.time * (3.1f + i * 0.8f) + i)) else 0f
            eqBands[i] += (target - eqBands[i]) * approach(7f, dt)
        }
        if (phase != Phase.PLAYING) {
            liveBpm = tuningFor(difficulty, song).bpm
        }

        // Update floating musical notes & neon hand sparkles.
        for (n in notes) {
            n.age += dt
            n.x += (n.vx + sin(frame.time * 4f + n.y * 8f) * 0.04f) * dt
            n.y += n.vy * dt
        }
        notes.removeAll { it.age > 1.6f }
        for (sp in handSparkles) {
            sp.age += dt
            sp.y += 0.045f * dt
        }
        handSparkles.removeAll { it.age > 0.42f }

        // Spawn gentle neon sparkles from the player's wrists while dancing!
        if (phase == Phase.PLAYING && frame.input.hasBody && fxRng.nextFloat() < dt * 18f) {
            val lw = Joint.LEFT_WRIST.ordinal; val rw = Joint.RIGHT_WRIST.ordinal
            val pick = if (fxRng.nextBoolean()) lw else rw
            if (body.visible[pick]) {
                val glowR = if (lockedIn) 0.45f else 0.28f
                val glowG = if (lockedIn) 1.0f else 0.92f
                val glowB = if (lockedIn) 0.65f else 1.0f
                handSparkles += RibbonPt(body.sx[pick], body.sy[pick], 0f, glowR, glowG, glowB)
            }
        }

        // Animate the dance coach smoothly toward the active move (or preview moves on the title screen).
        val target = if (phase == Phase.PLAYING) currentMove else {
            previewClock += dt
            if (previewClock > 1.8f) {
                previewClock = 0f
                val all = Move.entries
                previewMove = all[(previewMove.ordinal + 1) % all.size]
            }
            previewMove
        }
        val k = approach(10f, dt)
        coachPos[0] += (target.leX - coachPos[0]) * k
        coachPos[1] += (target.leY - coachPos[1]) * k
        coachPos[2] += (target.lwX - coachPos[2]) * k
        coachPos[3] += (target.lwY - coachPos[3]) * k
        coachPos[4] += (target.reX - coachPos[4]) * k
        coachPos[5] += (target.reY - coachPos[5]) * k
        coachPos[6] += (target.rwX - coachPos[6]) * k
        coachPos[7] += (target.rwY - coachPos[7]) * k
        coachPos[8] += (target.lean - coachPos[8]) * k
        coachPos[9] += (target.duck - coachPos[9]) * k
    }

    override fun updatePlaying(dt: Float) {
        val audio = frame.input.audioBeat
        val liveMicActive = activeSong == Song.CUSTOM && audio.signalActive

        // In My Music / Spotify mode, smoothly lock onto the live song's BPM & 4-band audio energy!
        if (liveMicActive) {
            eqBands[0] = maxOf(eqBands[0], audio.bass)
            eqBands[1] = maxOf(eqBands[1], audio.midLow)
            eqBands[2] = maxOf(eqBands[2], audio.midHigh)
            eqBands[3] = maxOf(eqBands[3], audio.treble)
            if (audio.bpm > 0f && audio.confidence >= 0.18f) {
                val clamped = audio.bpm.coerceIn(72f, 165f)
                liveBpm += (clamped - liveBpm) * approach(4.5f, dt)
                liveBeatLocked = audio.confidence >= 0.30f
            } else {
                liveBeatLocked = false
            }
            if (audio.beatCount > lastAudioBeatCount) {
                val delta = (audio.beatCount - lastAudioBeatCount).coerceAtMost(2)
                lastAudioBeatCount = audio.beatCount
                liveBeatsDetected += delta
                beatPulse = 1f
                audioBeatsInMove += delta
                barBeat = (audioBeatsInMove - 1).coerceIn(0, BEATS_PER_MOVE - 1)
                spawnNotes(aspect * 0.285f, 0.64f, 1)
            } else if (audio.beatPulse > beatPulse) {
                beatPulse = audio.beatPulse
            }
        } else {
            liveBeatLocked = false
            liveBpm += (tune.bpm - liveBpm) * approach(3f, dt)
            lastAudioBeatCount = audio.beatCount
        }

        val effectiveBpm = liveBpm.coerceIn(72f, 165f)
        val beatSeconds = 60f / effectiveBpm
        val stepSeconds = beatSeconds * 0.5f // 8th-note sequencer grid
        val barSeconds = beatSeconds * BEATS_PER_MOVE

        songTime += dt
        moveTime += dt

        // Advance the music sequencer on every 8th note (or gentle fallback pulses if Spotify is quiet).
        val step = (songTime / stepSeconds).toInt()
        if (step > lastStep) {
            lastStep = step
            if (!liveMicActive) {
                playMusicStep(step, stepSeconds)
            }
        }
        if (!liveMicActive) {
            barBeat = ((moveTime / beatSeconds).toInt()).coerceIn(0, BEATS_PER_MOVE - 1)
        }

        // Track standing shoulder height for Drop Low detection (only update while upright).
        updateStandingHeight()

        // Evaluate how well the player matches the current dance move.
        val input = frame.input
        if (!input.hasBody && input.taps > 0) touchPulse = 0.65f
        val rawMatch = when {
            input.hasBody -> evaluateMatch(currentMove, input.body)
            touchPulse > 0f -> 0.95f
            else -> 0f
        }
        matchNow += (rawMatch - matchNow) * approach(14f, dt)

        if (rawMatch >= tune.matchThreshold) {
            matchedSeconds += dt
        }
        moveFill = (matchedSeconds / tune.holdTarget).coerceIn(0f, 1f)

        // Instant joyful sparkle once the player locks in the pose cleanly.
        if (!lockedIn && moveFill >= 1f) {
            lockedIn = true
            frame.sound.play(Sfx.POP, 0.7f, 0.35f)
            spawnNotes(aspect * 0.715f, 0.58f, 4)
        }

        // Advance to the next move after 4 live beats (with min duration guard) or 1 full bar.
        val advanceOnLiveBeats = liveMicActive && liveBeatLocked && audioBeatsInMove >= BEATS_PER_MOVE && moveTime >= beatSeconds * 2.6f
        if (advanceOnLiveBeats || moveTime >= barSeconds) {
            scoreCurrentMove()
            moveIndex++
            if (moveIndex >= routine.size) {
                endRound(overMessage())
                return
            }
            moveTime = if (advanceOnLiveBeats) 0f else (moveTime - barSeconds).coerceAtLeast(0f)
            audioBeatsInMove = 0
            barBeat = 0
            matchedSeconds = 0f
            moveFill = 0f
            lockedIn = false
        }
    }

    private fun scoreCurrentMove() {
        val cx = aspect * 0.5f
        val py = 0.77f
        val holdRatio = matchedSeconds / tune.holdTarget
        when {
            holdRatio >= 1.0f -> {
                matchedMoves++
                perfectMoves++
                streak++
                bestStreak = maxOf(bestStreak, streak)
                val bonus = if (streak >= 3) minOf(streak, 8) * 15 else 0
                addScore(150 + bonus, aspect * 0.715f, py, 0.45f, 1f, 0.65f)
                banner("PERFECT!", if (streak >= 3) "$streak in a row!" else currentMove.label, 0.45f, 1f, 0.65f, 0.85f)
                frame.sound.play(Sfx.CHIME, 0.7f)
                if (streak % 4 == 0) {
                    frame.sound.play(Sfx.CHEER, 0.5f)
                    confetti(cx, 0.65f, 40)
                }
            }
            holdRatio >= 0.6f -> {
                matchedMoves++
                streak++
                bestStreak = maxOf(bestStreak, streak)
                val bonus = if (streak >= 3) minOf(streak, 8) * 10 else 0
                addScore(100 + bonus, aspect * 0.715f, py, 1f, 0.92f, 0.35f)
                floater("GREAT!", cx, 0.62f, 0.06f, 1f, 0.92f, 0.35f)
                frame.sound.play(Sfx.POP, 0.6f)
            }
            holdRatio >= 0.3f -> {
                matchedMoves++
                streak++
                bestStreak = maxOf(bestStreak, streak)
                addScore(50, aspect * 0.715f, py, 0.6f, 0.9f, 1f)
                floater("GOOD!", cx, 0.62f, 0.055f, 0.6f, 0.9f, 1f)
                frame.sound.play(Sfx.CLICK, 0.6f)
            }
            else -> {
                streak = 0
                floater("Keep grooving!", cx, 0.60f, 0.048f, 1f, 0.75f, 0.55f)
            }
        }
    }

    private fun overMessage(): String {
        val total = routine.size.coerceAtLeast(1)
        val pct = matchedMoves * 100 / total
        return when {
            pct >= 85 -> "Dance Superstar! $matchedMoves/$total moves!"
            pct >= 55 -> "Awesome moves! $matchedMoves/$total matched!"
            matchedMoves > 0 -> "Fun groove! $matchedMoves/$total moves!"
            else -> "Great warm-up! Dance again?"
        }
    }

    override fun drawOverDetails() {
        label("Score $score", aspect / 2f, 0.58f, 0.1f)
        label("$matchedMoves / ${routine.size} moves   ·   $perfectMoves perfect   ·   Best streak $bestStreak", aspect / 2f, 0.5f, 0.042f, 0.85f, 0.95f, 1f)
    }

    // --- Beat-synced synthesized dance tracks ---------------------------------------------------

    /** Plays one 8th-note step of the selected dance track (or pulses silently in My Music fallback). */
    private fun playMusicStep(step: Int, stepSec: Float) {
        val inBar = step % 8
        val bar = (step / 8) % 4
        val chorus = ((step / 32) % 2) == 1
        val snd = frame.sound

        // Pulse stage lights and spawn musical notes on every quarter-note beat.
        if (inBar % 2 == 0) {
            beatPulse = 1f
            eqBands[0] = maxOf(eqBands[0], 0.88f)
            spawnNotes(aspect * 0.285f, 0.64f, 1)
        }

        // In My Music mode (while waiting for mic audio), keep gentle idle groove pulses.
        if (activeSong == Song.CUSTOM) {
            if (inBar % 2 == 1) eqBands[2] = maxOf(eqBands[2], 0.35f)
            return
        }

        // When Android plays the studio-mastered OGG soundtrack, keep all EQ gauges, stage lights,
        // and coach beats locked to the exact BPM without competing basic synth bleeps!
        if (settings.hasBundledMusic) {
            if (inBar == 0 || inBar == 4 || (chorus && inBar == 6)) eqBands[0] = 1f
            eqBands[1] = maxOf(eqBands[1], if (inBar % 2 == 0) 0.85f else 0.70f)
            if (inBar == 2 || inBar == 6) eqBands[2] = 0.94f
            if (inBar % 2 == 1) eqBands[3] = maxOf(eqBands[3], if (chorus) 0.92f else 0.78f)
            return
        }

        when (activeSong) {
            Song.DISCO, Song.KIDS_BAA, Song.KIDS_HICKORY, Song.KIDS_ROW -> {
                if (inBar == 0 || inBar == 4 || (chorus && inBar == 6)) {
                    snd.play(Sfx.KICK, 0.65f, 0f)
                    eqBands[0] = 1f
                }
                if (inBar == 2 || inBar == 6) {
                    snd.play(Sfx.CLAP, 0.45f, 0f)
                    eqBands[2] = 0.92f
                }
                if (inBar % 2 == 1) {
                    snd.play(Sfx.HIHAT, 0.3f, if (inBar == 1 || inBar == 5) -0.25f else 0.25f)
                    eqBands[3] = 0.78f
                }

                val bassRoot = BASS_ROOTS[bar]
                val bassFreq = if (inBar % 2 == 0) bassRoot else bassRoot * 2f
                if (inBar == 0 || inBar == 2 || inBar == 4 || inBar == 5 || inBar == 6) {
                    snd.playNote(bassFreq, stepSec * 0.85f, Wave.TRIANGLE, 0.28f, -0.15f)
                    eqBands[1] = maxOf(eqBands[1], 0.82f)
                }
                if (inBar == 2 || inBar == 6) {
                    for (f in CHORDS[bar]) snd.playNote(f, stepSec * 0.75f, Wave.SINE, 0.09f, 0.2f)
                }
                val noteHz = (if (chorus) MELODY_CHORUS[bar] else MELODY_VERSE[bar])[inBar]
                if (noteHz > 0f) {
                    snd.playNote(noteHz, stepSec * 1.1f, if (chorus) Wave.SQUARE else Wave.SINE, if (chorus) 0.13f else 0.2f, 0.1f)
                    eqBands[2] = maxOf(eqBands[2], 0.85f)
                    eqBands[3] = maxOf(eqBands[3], if (chorus) 0.9f else 0.6f)
                }
            }
            Song.FUNKY, Song.KIDS_TWINKLE, Song.KIDS_WHEELS, Song.KIDS_HUMPTY, Song.KIDS_SPIDER, Song.KIDS_JACK -> {
                if (inBar == 0 || inBar == 3 || inBar == 4 || (chorus && inBar == 7)) {
                    snd.play(Sfx.KICK, 0.68f, 0f)
                    eqBands[0] = 1f
                }
                if (inBar == 2 || inBar == 6) {
                    snd.play(Sfx.CLAP, 0.52f, 0f)
                    eqBands[2] = 0.95f
                }
                if (inBar != 2 && inBar != 6) {
                    snd.play(Sfx.HIHAT, if (inBar % 2 == 1) 0.32f else 0.18f, if (inBar < 4) -0.2f else 0.2f)
                    eqBands[3] = 0.75f
                }

                val bHz = FUNK_BASS[bar][inBar]
                if (bHz > 0f) {
                    snd.playNote(bHz, stepSec * 0.72f, Wave.TRIANGLE, 0.32f, -0.2f)
                    eqBands[1] = 0.9f
                }
                if (inBar == 1 || inBar == 5) {
                    for (f in FUNK_CHORDS[bar]) snd.playNote(f, stepSec * 0.55f, Wave.SINE, 0.085f, 0.22f)
                    eqBands[2] = maxOf(eqBands[2], 0.76f)
                }
                val lead = (if (chorus) FUNK_CHORUS[bar] else FUNK_VERSE[bar])[inBar]
                if (lead > 0f) {
                    snd.playNote(lead, stepSec * 0.8f, Wave.SQUARE, 0.12f, 0.15f)
                    eqBands[3] = maxOf(eqBands[3], 0.85f)
                }
            }
            Song.ELECTRO, Song.KIDS_MCDONALD, Song.KIDS_LAMB -> {
                if (inBar % 2 == 0) {
                    snd.play(Sfx.KICK, 0.65f, 0f)
                    eqBands[0] = 1f
                }
                if (inBar == 2 || inBar == 6) {
                    snd.play(Sfx.CLAP, 0.48f, 0f)
                    eqBands[2] = 0.92f
                }
                if (inBar % 2 == 1) {
                    snd.play(Sfx.HIHAT, 0.34f, if (inBar == 1 || inBar == 5) -0.3f else 0.3f)
                    eqBands[3] = 0.88f
                }

                val root = ELECTRO_BASS[bar]
                snd.playNote(if (inBar % 2 == 0) root else root * 2f, stepSec * 0.7f, Wave.TRIANGLE, 0.27f, -0.15f)
                eqBands[1] = 0.85f
                val arp = ELECTRO_ARP[bar][inBar]
                snd.playNote(arp, stepSec * 0.65f, Wave.SINE, 0.13f, -0.2f)
                eqBands[2] = maxOf(eqBands[2], 0.78f)
                val lead = (if (chorus) ELECTRO_CHORUS[bar] else ELECTRO_VERSE[bar])[inBar]
                if (lead > 0f) {
                    snd.playNote(lead, stepSec * 0.95f, Wave.SQUARE, 0.13f, 0.18f)
                    eqBands[3] = maxOf(eqBands[3], 0.95f)
                }
            }
            Song.CUSTOM -> Unit
        }
    }

    private fun spawnNotes(x: Float, y: Float, count: Int) {
        repeat(count) {
            val c = NOTE_COLORS[fxRng.nextInt(NOTE_COLORS.size)]
            notes += MusicNote(
                x + (fxRng.nextFloat() - 0.5f) * 0.18f,
                y + (fxRng.nextFloat() - 0.5f) * 0.08f,
                (fxRng.nextFloat() - 0.5f) * 0.06f,
                0.12f + fxRng.nextFloat() * 0.1f,
                0f, c[0], c[1], c[2],
            )
        }
    }

    // --- Pose matching --------------------------------------------------------------------------

    private fun updateStandingHeight() {
        val pose = frame.input.pose ?: return
        val ls = Joint.LEFT_SHOULDER; val rs = Joint.RIGHT_SHOULDER
        val lh = Joint.LEFT_HIP; val rh = Joint.RIGHT_HIP
        if (!pose.visible(ls) || !pose.visible(rs)) return
        val sy = (pose.y(ls) + pose.y(rs)) * 0.5f
        val torso = if (pose.visible(lh) && pose.visible(rh)) {
            abs(sy - (pose.y(lh) + pose.y(rh)) * 0.5f)
        } else abs(pose.x(ls) - pose.x(rs)) * pose.imageAspect * 1.35f
        if (standShoulderY.isNaN()) {
            standShoulderY = sy
            standTorso = torso.coerceAtLeast(0.05f)
        } else if (sy > standShoulderY - standTorso * 0.15f) {
            standShoulderY += (sy - standShoulderY) * 0.015f
            standTorso += (torso.coerceAtLeast(0.05f) - standTorso) * 0.015f
        }
    }

    /**
     * Scores how well the player's current body pose matches [move] (0..1).
     * Uses screen-left vs screen-right wrists so matching always works like a mirror.
     */
    fun evaluateMatch(move: Move, body: BodyMapper): Float {
        val ls = Joint.LEFT_SHOULDER.ordinal; val rs = Joint.RIGHT_SHOULDER.ordinal
        val lw = Joint.LEFT_WRIST.ordinal; val rw = Joint.RIGHT_WRIST.ordinal
        val le = Joint.LEFT_ELBOW.ordinal; val re = Joint.RIGHT_ELBOW.ordinal
        if (!body.visible[ls] || !body.visible[rs] || !body.visible[lw] || !body.visible[rw]) return 0f
        val t = body.torsoOnScreen
        val shX = (body.sx[ls] + body.sx[rs]) * 0.5f
        val shY = (body.sy[ls] + body.sy[rs]) * 0.5f

        val leftFirst = body.sx[lw] <= body.sx[rw]
        val swL = if (leftFirst) lw else rw
        val swR = if (leftFirst) rw else lw
        val seL = if (leftFirst) le else re
        val seR = if (leftFirst) re else le

        val lx = (body.sx[swL] - shX) / t
        val ly = (body.sy[swL] - shY) / t
        val rx = (body.sx[swR] - shX) / t
        val ry = (body.sy[swR] - shY) / t

        fun ramp(value: Float, low: Float, high: Float) = ((value - low) / (high - low)).coerceIn(0f, 1f)
        fun near(value: Float, target: Float, tol: Float) = (1f - abs(value - target) / tol).coerceIn(0f, 1f)

        return when (move) {
            Move.HANDS_UP -> {
                val lUp = ramp(ly, 0.15f, 0.55f)
                val rUp = ramp(ry, 0.15f, 0.55f)
                minOf(lUp, rUp) * 0.6f + (lUp + rUp) * 0.2f
            }
            Move.T_POSE -> {
                val lOut = ramp(-lx, 0.38f, 0.85f)
                val rOut = ramp(rx, 0.38f, 0.85f)
                val lLvl = near(ly, 0f, 0.55f)
                val rLvl = near(ry, 0f, 0.55f)
                (lOut * lLvl + rOut * rLvl) * 0.5f
            }
            Move.LEFT_HIGH -> {
                val lUp = ramp(ly, 0.18f, 0.58f)
                val rDown = ramp(-ry, 0.05f, 0.45f)
                minOf(lUp, rDown) * 0.65f + (lUp + rDown) * 0.175f
            }
            Move.RIGHT_HIGH -> {
                val rUp = ramp(ry, 0.18f, 0.58f)
                val lDown = ramp(-ly, 0.05f, 0.45f)
                minOf(rUp, lDown) * 0.65f + (rUp + lDown) * 0.175f
            }
            Move.FLEX -> {
                val lWide = ramp(-lx, 0.25f, 0.62f)
                val rWide = ramp(rx, 0.25f, 0.62f)
                val lUp = ramp(ly, 0.08f, 0.42f)
                val rUp = ramp(ry, 0.08f, 0.42f)
                val elbowBonus = if (body.visible[seL] && body.visible[seR]) {
                    val lb = ramp((body.sy[swL] - body.sy[seL]) / t, 0.05f, 0.35f)
                    val rb = ramp((body.sy[swR] - body.sy[seR]) / t, 0.05f, 0.35f)
                    (lb + rb) * 0.5f
                } else 0.8f
                ((lWide * lUp + rWide * rUp) * 0.5f) * (0.4f + 0.6f * elbowBonus)
            }
            Move.DISCO_RIGHT -> {
                val rOut = ramp(rx, 0.28f, 0.72f)
                val rUp = ramp(ry, 0.15f, 0.55f)
                val lDown = ramp(-ly, 0.05f, 0.45f)
                minOf(rOut * rUp, lDown) * 0.6f + (rOut * rUp + lDown) * 0.2f
            }
            Move.DISCO_LEFT -> {
                val lOut = ramp(-lx, 0.28f, 0.72f)
                val lUp = ramp(ly, 0.15f, 0.55f)
                val rDown = ramp(-ry, 0.05f, 0.45f)
                minOf(lOut * lUp, rDown) * 0.6f + (lOut * lUp + rDown) * 0.2f
            }
            Move.GROOVE_LOW -> {
                val pose = frame.input.pose
                val dropScore = if (pose != null && !standShoulderY.isNaN() && pose.visible(Joint.LEFT_SHOULDER) && pose.visible(Joint.RIGHT_SHOULDER)) {
                    val sy = (pose.y(Joint.LEFT_SHOULDER) + pose.y(Joint.RIGHT_SHOULDER)) * 0.5f
                    ramp((standShoulderY - sy) / standTorso, 0.1f, 0.3f)
                } else 0f
                val armsLowWide = ramp(-lx, 0.35f, 0.7f) * ramp(rx, 0.35f, 0.7f) * ramp(-ly, 0.05f, 0.4f) * ramp(-ry, 0.05f, 0.4f)
                maxOf(dropScore, armsLowWide * 0.85f)
            }
            else -> {
                val dl = hypot(lx - move.lwX, ly - move.lwY)
                val dr = hypot(rx - move.rwX, ry - move.rwY)
                val sl = (1f - dl / 0.68f).coerceIn(0f, 1f)
                val sr = (1f - dr / 0.68f).coerceIn(0f, 1f)
                val armScore = minOf(sl, sr) * 0.62f + (sl + sr) * 0.19f
                if (move.duck >= 0.15f) {
                    val pose = frame.input.pose
                    val dropScore = if (pose != null && !standShoulderY.isNaN() && pose.visible(Joint.LEFT_SHOULDER) && pose.visible(Joint.RIGHT_SHOULDER)) {
                        val sy = (pose.y(Joint.LEFT_SHOULDER) + pose.y(Joint.RIGHT_SHOULDER)) * 0.5f
                        ramp((standShoulderY - sy) / standTorso, 0.08f, 0.24f)
                    } else 0f
                    armScore * 0.65f + dropScore * 0.35f
                } else {
                    armScore
                }
            }
        }
    }

    private fun snapCoachTo(m: Move) {
        coachPos[0] = m.leX; coachPos[1] = m.leY; coachPos[2] = m.lwX; coachPos[3] = m.lwY
        coachPos[4] = m.reX; coachPos[5] = m.reY; coachPos[6] = m.rwX; coachPos[7] = m.rwY
        coachPos[8] = m.lean; coachPos[9] = m.duck
    }

    // --- Drawing --------------------------------------------------------------------------------

    override fun drawBackground() {
        if (backdrop("bg_dance")) return
        stageShader.use()
        stageShader.set1f("uTime", frame.time)
        stageShader.set1f("uAspect", aspect)
        stageShader.set1f("uBeat", beatPulse)
        stageShader.set1f("uEnergy", (streak / 6f).coerceIn(0f, 1f))
        stageShader.set4f("uBands", eqBands[0], eqBands[1], eqBands[2], eqBands[3])
        stageShader.set1f("uTempo", (liveBpm / 110f).coerceIn(0.65f, 1.6f))
        gl.drawFullscreen()
    }

    /** Perspective elliptical neon stage spotlight pad on the dance floor. */
    private fun drawFloorSpotlight(x: Float, y: Float, rx: Float, r: Float, g: Float, b: Float, intensity: Float) {
        shape(Shapes.GLOW, x, y + 0.02f, rx * 1.45f, r, g, b, 0.36f * intensity)
        // Perspective flattened pad + glowing neon rim.
        panel(x, y, rx * 1.85f, rx * 0.44f, rx * 0.22f, r * 0.45f, g * 0.45f, b * 0.45f, 0.48f * intensity, rim = 0.95f)
        panel(x, y, rx * 1.45f, rx * 0.32f, rx * 0.16f, r, g, b, 0.28f * intensity)
    }

    override fun drawWorld() {
        val coachX = aspect * 0.285f
        val playerX = aspect * 0.715f

        // Perspective neon floor spotlight pads beneath Coach and Player.
        val coachPulse = 0.17f + 0.025f * beatPulse
        drawFloorSpotlight(coachX, 0.088f, coachPulse, 1f, 0.35f, 0.88f, 0.88f + 0.12f * beatPulse)

        val matchGlow = matchNow.coerceIn(0f, 1f)
        val pr = 0.22f + 0.22f * (1f - matchGlow)
        val pg = 0.68f + 0.32f * matchGlow
        val pb = 1f - 0.5f * matchGlow
        drawFloorSpotlight(playerX, 0.088f, 0.175f + 0.025f * matchGlow, pr, pg, pb, 0.85f + 0.3f * matchGlow)

        // Draw the Dance Coach on the left and the Player on the right.
        drawCoach(coachX, if (phase == Phase.PLAYING) 1f else 0.88f)
        drawAvatar(PLAYER_DANCER, if (phase == Phase.PLAYING) 1f else 0.85f, excited = matchNow > 0.65f || lockedIn)

        // Glowing neon hand sparkles trailing behind the player's wrists.
        for (sp in handSparkles) {
            val a = (1f - sp.age / 0.42f).coerceIn(0f, 1f)
            shape(Shapes.GLOW, sp.x, sp.y, 0.032f * a, sp.r, sp.g, sp.b, a * 0.65f)
            shape(Shapes.STAR, sp.x, sp.y, 0.012f * a, 1f, 1f, 1f, a * 0.9f, angle = sp.age * 8f)
        }

        // Floating musical notes.
        for (n in notes) {
            val a = (1f - n.age / 1.6f).coerceIn(0f, 1f)
            shape(Shapes.GLOW, n.x, n.y + 0.015f, 0.04f, n.r, n.g, n.b, a * 0.35f)
            shape(Shapes.DISC, n.x, n.y, 0.014f, n.r, n.g, n.b, a)
            capsule(n.x + 0.011f, n.y, n.x + 0.011f, n.y + 0.042f, 0.0035f, n.r, n.g, n.b, a)
            capsule(n.x + 0.011f, n.y + 0.042f, n.x + 0.03f, n.y + 0.034f, 0.004f, n.r, n.g, n.b, a)
        }

        // Stage badges & Dance HUD + live DJ Tempo & Beat Gauges during play.
        if (phase == Phase.PLAYING) {
            panel(coachX, 0.032f, 0.17f, 0.042f, 0.016f, 0.12f, 0.05f, 0.22f, 0.78f, rim = 0.75f)
            label("COACH", coachX, 0.032f, 0.028f, 1f, 0.65f, 0.95f, 0.95f)
            panel(playerX, 0.032f, 0.15f, 0.042f, 0.016f, 0.05f, 0.14f, 0.24f, 0.78f, rim = 0.75f)
            label("YOU", playerX, 0.032f, 0.028f, 0.55f, 0.95f, 1f, 0.95f)
            drawDanceHud()
        }
    }

    /** Draws the stylish animated Dance Coach character grooving to the beat on the left spotlight. */
    private fun drawCoach(cx: Float, alpha: Float) {
        val t = 0.225f
        val tempoScale = (liveBpm / 110f).coerceIn(0.7f, 1.5f)
        val bounce = sin(frame.time * 7f * tempoScale) * 0.007f + beatPulse * 0.022f
        val duck = coachPos[9] * t
        val lean = coachPos[8] * t

        val hipX = cx
        val hipY = 0.275f - duck * 0.62f + bounce
        val shX = cx + lean
        val shY = hipY + t - duck * 0.24f
        val shHalf = t * 0.34f
        val hipHalf = t * 0.23f

        val lsX = shX - shHalf; val rsX = shX + shHalf
        val lhX = hipX - hipHalf; val rhX = hipX + hipHalf
        val kneeSpread = t * (0.27f + coachPos[9] * 0.42f)
        val kneeY = (hipY + 0.092f) * 0.5f - duck * 0.18f
        val ankleY = 0.092f
        val shoe = floatArrayOf(0.14f, 0.12f, 0.2f)
        val sole = floatArrayOf(0.95f, 0.96f, 1f)
        val look = COACH

        // Ground contact shadow inside the spotlight.
        panel(cx, 0.084f, t * 0.95f, t * 0.22f, t * 0.11f, 0f, 0f, 0f, 0.32f * alpha)

        // Legs and two-tone LED sneakers with white soles.
        capsule(lhX, hipY, hipX - kneeSpread, kneeY, t * 0.095f, look.pants[0], look.pants[1], look.pants[2], alpha)
        capsule(hipX - kneeSpread, kneeY, hipX - t * 0.25f, ankleY, t * 0.085f, look.pants[0], look.pants[1], look.pants[2], alpha)
        capsule(rhX, hipY, hipX + kneeSpread, kneeY, t * 0.095f, look.pants[0], look.pants[1], look.pants[2], alpha)
        capsule(hipX + kneeSpread, kneeY, hipX + t * 0.25f, ankleY, t * 0.085f, look.pants[0], look.pants[1], look.pants[2], alpha)
        // White sneaker soles + neon-accented uppers.
        capsule(hipX - t * 0.25f, ankleY - t * 0.048f, hipX - t * 0.39f, ankleY - t * 0.056f, t * 0.036f, sole[0], sole[1], sole[2], alpha)
        capsule(hipX + t * 0.25f, ankleY - t * 0.048f, hipX + t * 0.39f, ankleY - t * 0.056f, t * 0.036f, sole[0], sole[1], sole[2], alpha)
        capsule(hipX - t * 0.25f, ankleY - t * 0.025f, hipX - t * 0.37f, ankleY - t * 0.036f, t * 0.052f, shoe[0], shoe[1], shoe[2], alpha)
        capsule(hipX + t * 0.25f, ankleY - t * 0.025f, hipX + t * 0.37f, ankleY - t * 0.036f, t * 0.052f, shoe[0], shoe[1], shoe[2], alpha)

        // Pants pelvis + tucked-in concert jacket torso + white collar + belt & gold buckle!
        capsule(lhX, hipY, rhX, hipY, t * 0.125f, look.pants[0], look.pants[1], look.pants[2], alpha)
        val width = t * 0.295f
        val collarY = shY + width * 0.62f
        val hr = t * 0.23f
        val headX = shX + sin(frame.time * 4f * tempoScale) * t * 0.02f
        val headY = collarY + hr * 1.15f + beatPulse * t * 0.032f
        capsule(shX, collarY - t * 0.05f, headX, headY - hr * 0.45f, t * 0.072f, look.skin[0] * 0.9f, look.skin[1] * 0.9f, look.skin[2] * 0.9f, alpha)
        // Tucked-in pop jacket (stops cleanly at the belt with zero bottom sliver!).
        val beltY = hipY + t * 0.06f
        val waistY = beltY + width * 0.92f
        capsule(shX, shY - width * 0.28f, hipX, waistY, width, look.shirt[0], look.shirt[1], look.shirt[2], alpha)
        // Pants upper waist panel right under the belt.
        panel(hipX, hipY + t * 0.02f, width * 1.88f, t * 0.14f, t * 0.04f, look.pants[0], look.pants[1], look.pants[2], alpha)
        // Crisp white collar trim.
        capsule(shX - width * 0.42f, collarY - t * 0.07f, shX + width * 0.42f, collarY - t * 0.07f, t * 0.032f, 0.98f, 0.98f, 1f, alpha)
        // Horizontal black belt + shiny gold buckle cleanly dividing jacket & pants!
        capsule(hipX - width * 0.92f, beltY, hipX + width * 0.92f, beltY, t * 0.042f, 0.14f, 0.12f, 0.18f, alpha)
        capsule(hipX - t * 0.045f, beltY, hipX + t * 0.045f, beltY, t * 0.046f, 1f, 0.86f, 0.3f, alpha)
        // Glowing golden star emblem on the Coach's chest!
        shape(Shapes.GLOW, (shX + hipX) * 0.5f, (shY + hipY) * 0.54f + t * 0.04f, t * 0.24f, 1f, 0.88f, 0.35f, (0.35f + 0.25f * beatPulse) * alpha)
        shape(Shapes.STAR, (shX + hipX) * 0.5f, (shY + hipY) * 0.54f + t * 0.04f, t * 0.145f, 1f, 0.92f, 0.35f, alpha, angle = sin(frame.time * 3f) * 0.15f)
        drawCharacterHead(headX, headY, hr, look, alpha, excited = streak >= 2 || beatPulse > 0.5f)

        // Arms animated from the smoothed move offsets with neon cuffs & wristbands.
        val leX = shX + coachPos[0] * t; val leY = shY + coachPos[1] * t
        val lwX = shX + coachPos[2] * t; val lwY = shY + coachPos[3] * t
        val reX = shX + coachPos[4] * t; val reY = shY + coachPos[5] * t
        val rwX = shX + coachPos[6] * t; val rwY = shY + coachPos[7] * t
        val slvR = look.shirt[0] * 0.82f; val slvG = look.shirt[1] * 0.82f; val slvB = look.shirt[2] * 0.88f
        capsule(lsX, shY, leX, leY, t * 0.085f, slvR, slvG, slvB, alpha)
        capsule(leX, leY, lwX, lwY, t * 0.068f, look.skin[0], look.skin[1], look.skin[2], alpha)
        shape(Shapes.DISC, leX + (lwX - leX) * 0.82f, leY + (lwY - leY) * 0.82f, t * 0.075f, look.hat[0], look.hat[1], look.hat[2], alpha)
        shape(Shapes.DISC, lwX, lwY, t * 0.095f, look.skin[0], look.skin[1], look.skin[2], alpha)

        capsule(rsX, shY, reX, reY, t * 0.085f, slvR, slvG, slvB, alpha)
        capsule(reX, reY, rwX, rwY, t * 0.068f, look.skin[0], look.skin[1], look.skin[2], alpha)
        shape(Shapes.DISC, reX + (rwX - reX) * 0.82f, reY + (rwY - reY) * 0.82f, t * 0.075f, look.hat[0], look.hat[1], look.hat[2], alpha)
        shape(Shapes.DISC, rwX, rwY, t * 0.095f, look.skin[0], look.skin[1], look.skin[2], alpha)
    }

    /** Draws the current dance move prompt, next-move preview, match ring, and live DJ Tempo & Beat Gauges. */
    private fun drawDanceHud() {
        val cx = aspect / 2f
        val move = currentMove

        // Center-top move callout banner with neon stage trim.
        panel(cx, 0.885f, 0.62f, 0.145f, 0.028f, 0.08f, 0.05f, 0.22f, 0.88f, rim = 0.95f)
        val pop = 1f + beatPulse * 0.08f
        label(move.label, cx, 0.916f, 0.062f * pop, 1f, 0.92f, 0.35f)
        label(move.cue, cx, 0.858f, 0.033f, 0.88f, 0.95f, 1f)

        // Next move preview chip (upper right under status pill).
        nextMove?.let { nm ->
            val nx = aspect - 0.21f
            val ny = 0.82f
            panel(nx, ny, 0.33f, 0.068f, 0.02f, 0.08f, 0.08f, 0.22f, 0.82f, rim = 0.65f)
            label("Next: ${nm.label}", nx, ny, 0.03f, 0.85f, 0.88f, 1f)
        }

        if (exitProgress > 0.12f) return

        // Match progress ring cleanly centered above the DJ Tempo & Beat Console.
        val mx = cx
        val my = 0.415f
        shape(Shapes.GLOW, mx, my, 0.11f, if (lockedIn) 0.4f else 0.3f, if (lockedIn) 1f else 0.85f, if (lockedIn) 0.55f else 1f, 0.28f + 0.22f * beatPulse)
        shape(Shapes.RING, mx, my, 0.068f, 1f, 1f, 1f, 0.24f, p1 = 0.14f)
        val fillColor = if (lockedIn) Triple(0.4f, 1f, 0.55f) else Triple(0.35f, 0.92f, 1f)
        shape(Shapes.PROGRESS, mx, my, 0.068f, fillColor.first, fillColor.second, fillColor.third, 1f, p1 = moveFill)
        if (lockedIn) {
            shape(Shapes.STAR, mx, my, 0.038f * (1f + beatPulse * 0.18f), 1f, 0.92f, 0.35f)
        } else {
            label("${(moveFill * 100).toInt()}%", mx, my, 0.036f, 1f, 1f, 1f)
        }
        if (streak >= 2) {
            label("STREAK x$streak", mx, my - 0.092f, 0.034f, 1f, 0.86f, 0.35f)
        }

        // Live DJ Tempo & Beat Gauge Console in the center floor bay between Coach and Player!
        drawDjTempoBeatDeck(cx, 0.132f)
    }

    /**
     * Sleek DJ Tempo & Beat Gauge Deck showing:
     *  - Semi-circular BPM Speedometer Gauge (60..180 BPM) with live sweeping needle + status badge
     *  - Live Thumping Beat Pulse Core + 4 glowing Beat Measure LED pads (1 · 2 · 3 · 4)
     *  - 8-bar reactive Audio Spectrum / VU Meter driven by Spotify mic audio (or built-in synth bands)
     */
    private fun drawDjTempoBeatDeck(cx: Float, cy: Float) {
        val deckW = 0.49f
        val deckH = 0.195f
        val audio = frame.input.audioBeat
        val isCustom = activeSong == Song.CUSTOM

        // Dark glass DJ console backing with subtle neon top accent line.
        panel(cx, cy, deckW, deckH, 0.026f, 0.06f, 0.05f, 0.16f, 0.88f, rim = 0.9f)
        val topLineY = cy + deckH * 0.5f - 0.008f
        val accentR = if (isCustom && liveBeatLocked) 0.25f else 0.95f
        val accentG = if (isCustom && liveBeatLocked) 0.95f else 0.35f
        val accentB = if (isCustom && liveBeatLocked) 0.55f else 0.92f
        capsule(cx - deckW * 0.42f, topLineY, cx + deckW * 0.42f, topLineY, 0.003f, accentR, accentG, accentB, 0.85f)

        // Vertical divider between BPM Speedometer (left) and Beat Pulse + Measure Pads (right).
        capsule(cx + 0.015f, cy - 0.015f, cx + 0.015f, cy + deckH * 0.38f, 0.002f, 0.7f, 0.75f, 1f, 0.28f)

        // --- LEFT HALF: Curved BPM Speedometer Gauge (60..180 BPM) ---
        val gx = cx - 0.115f
        val gy = cy + 0.029f
        val arcR = 0.046f
        val bpmNorm = ((liveBpm - 60f) / 120f).coerceIn(0f, 1f)
        val segments = 12
        for (i in 0 until segments) {
            val f0 = i / segments.toFloat()
            val f1 = (i + 0.82f) / segments.toFloat()
            val a0 = PI.toFloat() - f0 * PI.toFloat()
            val a1 = PI.toFloat() - f1 * PI.toFloat()
            val lit = f0 <= bpmNorm
            val sr = if (f0 < 0.4f) 0.22f else if (f0 < 0.75f) 1.0f else 1.0f
            val sg = if (f0 < 0.4f) 0.92f else if (f0 < 0.75f) 0.86f else 0.32f
            val sb = if (f0 < 0.4f) 1.0f else if (f0 < 0.75f) 0.28f else 0.75f
            capsule(
                gx + cos(a0) * arcR, gy + sin(a0) * arcR,
                gx + cos(a1) * arcR, gy + sin(a1) * arcR,
                if (lit) 0.0052f else 0.0036f,
                sr, sg, sb, if (lit) 0.95f else 0.22f,
            )
        }
        // Sweeping glowing needle pointing to exact live BPM!
        val needleAng = PI.toFloat() - bpmNorm * PI.toFloat()
        val nx = gx + cos(needleAng) * (arcR * 0.78f)
        val ny = gy + sin(needleAng) * (arcR * 0.78f)
        capsule(gx, gy, nx, ny, 0.0032f, 1f, 0.95f, 0.75f, 0.95f)
        shape(Shapes.DISC, gx, gy, 0.006f, 1f, 0.9f, 0.4f, 1f)

        // Digital BPM readout + Live Mic / Lock status badge cleanly underneath the gauge pivot.
        val bpmText = if (isCustom && !audio.signalActive) "-- BPM" else "${liveBpm.toInt()} BPM"
        label(bpmText, gx, cy + 0.003f, 0.025f, 1f, 0.96f, 0.6f)
        val modeBadge = when {
            isCustom && liveBeatLocked -> "LIVE LOCK"
            isCustom && audio.signalActive -> "TRACKING"
            isCustom && audio.listening -> "LISTENING"
            isCustom -> "PLAY MUSIC"
            else -> "TEMPO SYNC"
        }
        val (mr, mg, mb) = when {
            isCustom && liveBeatLocked -> Triple(0.35f, 1f, 0.62f)
            isCustom && audio.signalActive -> Triple(1f, 0.88f, 0.35f)
            isCustom -> Triple(0.55f, 0.85f, 1f)
            else -> Triple(0.85f, 0.72f, 1f)
        }
        label(modeBadge, gx, cy - 0.019f, 0.017f, mr, mg, mb, 0.95f)

        // --- RIGHT HALF: Pulsing Beat Core + 4-Beat Measure LED Pads ---
        val bx = cx + 0.125f
        val by = cy + 0.044f
        val pulseR = 0.020f + beatPulse * 0.008f
        shape(Shapes.GLOW, bx - 0.068f, by, 0.046f * (0.8f + 0.5f * beatPulse), 1f, 0.35f, 0.85f, 0.35f + 0.5f * beatPulse)
        shape(Shapes.RING, bx - 0.068f, by, 0.024f + (1f - beatPulse) * 0.015f, 0.4f, 1f, 0.8f, beatPulse * 0.85f, p1 = 0.14f)
        shape(Shapes.DISC, bx - 0.068f, by, pulseR * 0.68f, 1f, 0.42f + 0.5f * beatPulse, 0.85f, 0.95f)
        label("BEAT", bx + 0.015f, by + 0.009f, 0.022f, 0.92f, 0.95f, 1f)
        val beatSub = "${barBeat + 1} / $BEATS_PER_MOVE"
        label(beatSub, bx + 0.015f, by - 0.014f, 0.019f, 0.45f, 1f, 0.72f)

        // 4 glowing Beat Pads underneath.
        for (b in 0 until BEATS_PER_MOVE) {
            val px = cx + 0.058f + b * 0.045f
            val py = cy - 0.004f
            val on = b == barBeat
            val past = b < barBeat
            val (cr, cg, cb) = when {
                on -> Triple(0.35f, 1f, 0.62f)
                past -> Triple(1f, 0.82f, 0.3f)
                else -> Triple(0.38f, 0.42f, 0.62f)
            }
            if (on) shape(Shapes.GLOW, px, py, 0.032f + beatPulse * 0.01f, cr, cg, cb, 0.45f + 0.3f * beatPulse)
            panel(px, py, 0.034f, 0.024f, 0.008f, cr, cg, cb, if (on) 0.98f else if (past) 0.72f else 0.32f, rim = if (on) 1f else 0.3f)
        }

        // --- BOTTOM STRIP: Live 8-Bar Neon Audio Spectrum / VU Meter ---
        val vuBaseY = cy - deckH * 0.41f
        val vuMaxH = 0.042f
        val barCount = 8
        val spanW = deckW - 0.07f
        val stepX = spanW / barCount
        for (i in 0 until barCount) {
            val u = i / (barCount - 1f)
            val bandIdx = (i / 2).coerceIn(0, 3)
            val nextIdx = (bandIdx + 1).coerceIn(0, 3)
            val raw = (eqBands[bandIdx] * 0.72f + eqBands[nextIdx] * 0.28f)
            val jitter = 0.82f + 0.18f * sin(frame.time * 9f + i * 1.4f)
            val lvl = (raw * jitter + beatPulse * 0.12f).coerceIn(0.08f, 1f)
            val barX = cx - spanW * 0.5f + (i + 0.5f) * stepX
            val barH = vuMaxH * lvl
            // Track background.
            panel(barX, vuBaseY + vuMaxH * 0.5f, stepX * 0.64f, vuMaxH, 0.005f, 0.18f, 0.2f, 0.35f, 0.42f)
            // Glowing active level bar (cyan -> lime -> gold -> magenta across spectrum).
            val br = 0.18f + 0.82f * u
            val bg = 0.95f - 0.52f * u * u
            val bb = 1.0f - 0.25f * u
            panel(barX, vuBaseY + barH * 0.5f, stepX * 0.64f, barH, 0.005f, br, bg, bb, 0.95f)
        }
    }

    companion object {
        const val BEATS_PER_MOVE = 4

        val COACH = Avatar(
            shirt = floatArrayOf(0.95f, 0.28f, 0.65f),
            pants = floatArrayOf(0.2f, 0.18f, 0.42f),
            hat = floatArrayOf(0.25f, 0.92f, 0.95f),
            hatStyle = 2,
            hair = floatArrayOf(0.22f, 0.12f, 0.28f),
        )

        val PLAYER_DANCER = Avatar(
            shirt = floatArrayOf(0.25f, 0.82f, 0.92f),
            pants = floatArrayOf(0.22f, 0.22f, 0.48f),
            hat = floatArrayOf(1f, 0.42f, 0.72f),
            hatStyle = 2,
            hair = floatArrayOf(0.32f, 0.2f, 0.12f),
        )

        private val NOTE_COLORS = arrayOf(
            floatArrayOf(1f, 0.45f, 0.85f),
            floatArrayOf(0.35f, 0.95f, 1f),
            floatArrayOf(1f, 0.9f, 0.35f),
            floatArrayOf(0.5f, 1f, 0.6f),
        )

        // C3, G2, A2, F2 bass roots (Hz).
        private val BASS_ROOTS = floatArrayOf(130.81f, 98.00f, 110.00f, 87.31f)
        // Bright major/minor triads (Hz): C, G, Am, F.
        private val CHORDS = arrayOf(
            floatArrayOf(261.63f, 329.63f, 392.00f),
            floatArrayOf(196.00f, 246.94f, 293.66f),
            floatArrayOf(220.00f, 261.63f, 329.63f),
            floatArrayOf(174.61f, 220.00f, 261.63f),
        )
        // 8th-note upbeat kids dance melodies per bar (0 = rest).
        private val MELODY_VERSE = arrayOf(
            floatArrayOf(523.25f, 0f, 659.25f, 587.33f, 523.25f, 0f, 392.00f, 0f),
            floatArrayOf(587.33f, 0f, 659.25f, 587.33f, 493.88f, 0f, 392.00f, 0f),
            floatArrayOf(523.25f, 0f, 659.25f, 783.99f, 659.25f, 0f, 523.25f, 0f),
            floatArrayOf(698.46f, 0f, 659.25f, 587.33f, 523.25f, 0f, 587.33f, 0f),
        )
        private val MELODY_CHORUS = arrayOf(
            floatArrayOf(783.99f, 0f, 783.99f, 880.00f, 1046.50f, 0f, 783.99f, 0f),
            floatArrayOf(783.99f, 659.25f, 587.33f, 659.25f, 783.99f, 0f, 587.33f, 0f),
            floatArrayOf(880.00f, 0f, 880.00f, 783.99f, 659.25f, 0f, 523.25f, 0f),
            floatArrayOf(698.46f, 783.99f, 880.00f, 783.99f, 659.25f, 0f, 523.25f, 0f),
        )

        // Funky Groove: Dm - G - Bb - A syncopated bass, stabs, and pentatonic lead.
        private val FUNK_BASS = arrayOf(
            floatArrayOf(146.83f, 0f, 146.83f, 174.61f, 0f, 220.00f, 196.00f, 146.83f),
            floatArrayOf(98.00f, 0f, 196.00f, 146.83f, 0f, 196.00f, 174.61f, 146.83f),
            floatArrayOf(116.54f, 0f, 116.54f, 146.83f, 0f, 174.61f, 146.83f, 116.54f),
            floatArrayOf(110.00f, 0f, 220.00f, 164.81f, 146.83f, 0f, 130.81f, 110.00f),
        )
        private val FUNK_CHORDS = arrayOf(
            floatArrayOf(293.66f, 349.23f, 440.00f),
            floatArrayOf(196.00f, 246.94f, 293.66f),
            floatArrayOf(233.08f, 293.66f, 349.23f),
            floatArrayOf(220.00f, 277.18f, 329.63f),
        )
        private val FUNK_VERSE = arrayOf(
            floatArrayOf(587.33f, 0f, 523.25f, 587.33f, 0f, 698.46f, 587.33f, 0f),
            floatArrayOf(0f, 523.25f, 587.33f, 0f, 440.00f, 523.25f, 0f, 392.00f),
            floatArrayOf(466.16f, 0f, 523.25f, 587.33f, 0f, 698.46f, 659.25f, 0f),
            floatArrayOf(587.33f, 0f, 523.25f, 440.00f, 0f, 523.25f, 587.33f, 0f),
        )
        private val FUNK_CHORUS = arrayOf(
            floatArrayOf(880.00f, 0f, 783.99f, 698.46f, 587.33f, 0f, 698.46f, 0f),
            floatArrayOf(783.99f, 0f, 698.46f, 587.33f, 523.25f, 0f, 587.33f, 0f),
            floatArrayOf(698.46f, 0f, 783.99f, 880.00f, 0f, 783.99f, 698.46f, 0f),
            floatArrayOf(659.25f, 698.46f, 783.99f, 0f, 659.25f, 0f, 587.33f, 0f),
        )

        // Electro Party: G - D - Em - C arcade synth progression.
        private val ELECTRO_BASS = floatArrayOf(98.00f, 146.83f, 82.41f, 130.81f)
        private val ELECTRO_ARP = arrayOf(
            floatArrayOf(392.00f, 493.88f, 587.33f, 493.88f, 392.00f, 493.88f, 587.33f, 783.99f),
            floatArrayOf(293.66f, 369.99f, 440.00f, 369.99f, 293.66f, 369.99f, 440.00f, 587.33f),
            floatArrayOf(329.63f, 392.00f, 493.88f, 392.00f, 329.63f, 392.00f, 493.88f, 659.25f),
            floatArrayOf(261.63f, 329.63f, 392.00f, 329.63f, 261.63f, 329.63f, 392.00f, 523.25f),
        )
        private val ELECTRO_VERSE = arrayOf(
            floatArrayOf(783.99f, 0f, 659.25f, 0f, 587.33f, 0f, 493.88f, 587.33f),
            floatArrayOf(739.99f, 0f, 587.33f, 0f, 440.00f, 0f, 587.33f, 0f),
            floatArrayOf(659.25f, 0f, 783.99f, 0f, 987.77f, 0f, 783.99f, 659.25f),
            floatArrayOf(523.25f, 0f, 659.25f, 0f, 783.99f, 0f, 587.33f, 0f),
        )
        private val ELECTRO_CHORUS = arrayOf(
            floatArrayOf(783.99f, 880.00f, 987.77f, 0f, 987.77f, 880.00f, 783.99f, 0f),
            floatArrayOf(880.00f, 783.99f, 739.99f, 0f, 587.33f, 0f, 739.99f, 880.00f),
            floatArrayOf(987.77f, 0f, 880.00f, 783.99f, 659.25f, 0f, 783.99f, 0f),
            floatArrayOf(1046.50f, 0f, 987.77f, 880.00f, 783.99f, 0f, 587.33f, 0f),
        )
    }
}
