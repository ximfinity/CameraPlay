#version 300 es
precision highp float;
#include "noise.glsl"

// THE BALLPARK, ray-traced per pixel: sunlit volumetric sky, stadium floodlight towers,
// center-field Jumbotron, two-tier stands with an animated LED ribbon board, fluttering roof
// pennants, yellow foul poles, padded outfield wall with distance markers, and a lush kid-sized
// diamond (mowed stadium turf, fine-grained clay infield, raised mound, crisp chalk & bases).
// The camera basis matches Camera3D.kt so projected sprites sit exactly on this ground.
// World: meters, home plate at the origin, y up, +z toward the pitcher, +x toward first base.

in vec2 vUv;
out vec4 fragColor;

uniform float uTime;
uniform vec3 uCamPos;
uniform vec3 uCamRight;
uniform vec3 uCamUp;
uniform vec3 uCamFwd;
uniform float uTanHalfFov;
uniform float uAspect;
uniform float uFenceR;
uniform float uFenceH;
uniform vec4 uBall;      // xyz position, w = visible
uniform float uCelebrate; // 0..1 celebration pulse on Home Runs & big hits

const float PI = 3.14159265;
const float TAU = 6.2831853;
const float BASE = 18.29;      // 60 ft base paths (Little League)
const float MOUND_Z = 14.0;
const float STANDS_SLOPE = 0.62;
const float STANDS_DEPTH = 34.0;
const vec3 SUN = normalize(vec3(-0.38, 0.52, 0.76));

vec3 sky(vec3 d) {
    float h = clamp(d.y, 0.0, 1.0);
    // Crisp golden-afternoon azure zenith fading into a bright warm horizon glow.
    vec3 horizon = vec3(0.76, 0.88, 0.99);
    vec3 midSky  = vec3(0.32, 0.62, 0.94);
    vec3 zenith  = vec3(0.14, 0.38, 0.82);
    vec3 col = mix(horizon, midSky, smoothstep(0.0, 0.32, h));
    col = mix(col, zenith, smoothstep(0.25, 0.95, h));

    // Warm sunlit atmospheric scattering toward the sun.
    float sunDot = max(dot(d, SUN), 0.0);
    col += vec3(1.0, 0.88, 0.65) * (pow(sunDot, 5.0) * 0.24 + pow(sunDot, 28.0) * 0.22);
    col += vec3(1.0, 0.97, 0.86) * pow(sunDot, 360.0) * 2.2;

    // Volumetric sunlit cumulus clouds with warm cream tops and cool blue undersides.
    if (d.y > 0.015) {
        vec2 q = d.xz / (d.y + 0.10) * 1.15 + vec2(uTime * 0.016, uTime * 0.004);
        float c1 = fbm2(q * 0.55, 4) * 0.5 + 0.5;
        float c2 = fbm2((q + vec2(0.14, -0.10)) * 0.55, 3) * 0.5 + 0.5; // sun-shifted sample for 3D puff lighting
        float density = smoothstep(0.50, 0.82, c1) * smoothstep(0.015, 0.16, d.y);
        float shade = clamp((c1 - c2) * 3.0 + 0.55, 0.0, 1.0);
        vec3 cloudDark = mix(vec3(0.66, 0.77, 0.90), vec3(0.84, 0.88, 0.95), h);
        vec3 cloudLit  = vec3(1.0, 0.99, 0.95) + vec3(0.12, 0.08, 0.0) * pow(sunDot, 4.0);
        vec3 cloudCol  = mix(cloudDark, cloudLit, shade);
        col = mix(col, cloudCol, density * 0.9);
    }
    return col;
}

/** Chalk line mask for distance [d] (m) from the line's center with half-width [w]. */
float chalk(float d, float w, float aa) {
    return 1.0 - smoothstep(w - aa, w + aa, abs(d));
}

float sdBox2(vec2 p, vec2 b) {
    vec2 q = abs(p) - b;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0);
}

vec3 ground(vec3 p) {
    vec2 g = p.xz;
    float aa = max(fwidth(g.x) + fwidth(g.y), 0.01);
    float r = length(g);
    float spray = degrees(atan(g.x, g.y));
    bool fair = g.y > 0.0 && abs(spray) <= 45.0;

    // Smooth, natural mowed stadium grass (no blocky floor() pixels!).
    float bladeMacro = fbm2(g * 0.22, 3);
    float bladeMicro = snoise(g * 3.2) * 0.5 + snoise(g * 9.5) * 0.25;
    float fineFade = 1.0 - smoothstep(10.0, 55.0, r);
    vec3 grassRich  = vec3(0.15, 0.52, 0.17);
    vec3 grassLight = vec3(0.28, 0.66, 0.22);
    vec3 grass = mix(grassRich, grassLight, 0.45 + 0.18 * bladeMacro);
    grass *= 1.0 + bladeMicro * 0.045 * fineFade;

    // Diamond-aligned mowed checkerboard stripes in fair territory, crisp parallel stripes in foul territory.
    vec2 uv = vec2(g.x + g.y, g.y - g.x) * 0.7071;
    if (fair) {
        float sx = sin(uv.x * (PI / 4.2));
        float sy = sin(uv.y * (PI / 4.2));
        float stripeX = smoothstep(-0.10, 0.10, sx);
        float stripeY = smoothstep(-0.10, 0.10, sy);
        float checker = abs(stripeX - stripeY);
        grass = mix(grass * 0.91, grass * 1.07 + vec3(0.02, 0.03, 0.0), checker);
    } else {
        float fStripe = smoothstep(-0.1, 0.1, sin(g.x * 0.85));
        grass *= mix(0.86, 0.95, fStripe);
    }
    vec3 col = grass;

    // Smooth fine-grained infield clay with subtle drag-rake grooves and warm moisture variation.
    float clayNoise = fbm2(g * 1.4, 3);
    float clayGrain = snoise(g * 11.0) * 0.5 + snoise(g * 26.0) * 0.3;
    float rakeArc = sin(length(g - vec2(0.0, MOUND_Z)) * 18.0) * 0.022 * fineFade;
    vec3 clayDry  = vec3(0.76, 0.54, 0.34);
    vec3 clayDamp = vec3(0.58, 0.38, 0.23);
    vec3 dirt = mix(clayDamp, clayDry, clamp(0.60 + 0.25 * clayNoise, 0.0, 1.0));
    dirt *= 1.0 + (clayGrain * 0.055 * fineFade) + rakeArc;

    // Infield arc, base paths, home plate circle, raised mound, and crushed-brick warning track.
    float arc = length(g - vec2(0.0, MOUND_Z)) - 15.2;
    float innerGrass = sdBox2(uv - vec2(BASE * 0.5), vec2(BASE * 0.5 - 1.35));
    float infield = max(arc, -innerGrass);
    infield = max(infield, abs(spray) - 47.0);
    float home = r - 3.6;
    float moundDist = length(g - vec2(0.0, MOUND_Z));
    float mound = moundDist - 2.65;
    float track = uFenceR - 3.4 - r;
    float d = min(min(infield, home), min(mound, track));

    // Slightly redder crushed-brick clay for the outfield warning track.
    vec3 trackClay = dirt * vec3(0.95, 0.78, 0.70);
    float isTrack = 1.0 - smoothstep(-aa * 2.0, aa * 2.0, track);
    vec3 finalDirt = mix(dirt, trackClay, isTrack);

    // Subtle turf lip ambient occlusion right where grass meets dirt.
    float edgeLip = exp(-abs(d) * 7.5) * 0.16;
    col *= 1.0 - edgeLip * smoothstep(-0.02, 0.18, d);
    col = mix(col, finalDirt, 1.0 - smoothstep(-aa * 1.4, aa * 1.4, d));

    // Slightly worn, darker clay inside the batter's boxes and around home plate.
    float homeWear = exp(-r * r * 0.32) * 0.14;
    col *= 1.0 - homeWear;

    // 3D hemispherical normal shading on the raised pitcher's mound!
    if (moundDist < 2.65) {
        vec2 md = (g - vec2(0.0, MOUND_Z)) / 2.65;
        float moundMask = 1.0 - smoothstep(0.65, 1.0, length(md));
        vec3 mNorm = normalize(vec3(md.x * 0.45, 1.0, md.y * 0.45));
        float mLight = 0.75 + 0.35 * max(dot(mNorm, SUN), 0.0);
        col *= mix(1.0, mLight, moundMask);
    }

    // Soft ambient occlusion at the base of the outfield wall.
    float wallAo = smoothstep(uFenceR - 2.2, uFenceR, r);
    col *= 1.0 - wallAo * 0.28;

    // Chalk lines with gentle dust texture: foul lines, batter's boxes, catcher's arc, bases, plate, rubber.
    float chalkDust = 0.90 + 0.10 * snoise(g * 14.0);
    float lines = 0.0;
    if (uv.x > 0.0) lines = max(lines, chalk(uv.y, 0.065, aa));
    if (uv.y > 0.0) lines = max(lines, chalk(uv.x, 0.065, aa));
    for (int s = 0; s < 2; s++) {
        float side = s == 0 ? -1.0 : 1.0;
        float box = sdBox2(g - vec2(side * 0.85, 0.0), vec2(0.45, 0.9));
        lines = max(lines, chalk(box, 0.042, aa));
    }
    // Home plate with subtle dark bevel shadow.
    float plate = max(max(abs(g.x) - 0.215, g.y), (abs(g.x) - g.y - 0.43) * 0.7071);
    float plateShadow = 1.0 - smoothstep(0.0, 0.08, plate);
    col *= 1.0 - plateShadow * 0.22 * step(0.0, plate);
    lines = max(lines, 1.0 - smoothstep(-aa, aa, plate));

    // Crisp 3D-beveled white bases with soft sun-side drop shadows.
    vec2 bases[3];
    bases[0] = vec2(BASE, 0.0); bases[1] = vec2(BASE, BASE); bases[2] = vec2(0.0, BASE);
    for (int i = 0; i < 3; i++) {
        float bd = sdBox2(uv - bases[i], vec2(0.20));
        float bsh = sdBox2(uv - bases[i] + vec2(-0.05, 0.05), vec2(0.21));
        col *= 1.0 - (1.0 - smoothstep(-aa, aa + 0.04, bsh)) * 0.25 * step(0.0, bd);
        lines = max(lines, 1.0 - smoothstep(-aa, aa, bd));
    }
    // Pitching rubber.
    lines = max(lines, 1.0 - smoothstep(-aa, aa, sdBox2(g - vec2(0.0, MOUND_Z + 0.3), vec2(0.30, 0.075))));
    col = mix(col, vec3(0.97, 0.97, 0.94) * chalkDust, lines * (r < uFenceR - 0.1 ? 1.0 : 0.0));

    // The ball's shadow, softer and fainter the higher it flies.
    if (uBall.w > 0.5) {
        float h = max(uBall.y, 0.0);
        float rad = 0.12 + h * 0.032;
        float sh = 1.0 - smoothstep(rad * 0.35, rad, length(g - uBall.xz));
        col *= 1.0 - sh * 0.55 / (1.0 + h * 0.22);
    }

    // Warm afternoon sun highlight across the field.
    col *= vec3(1.03, 1.01, 0.96);
    return col;
}

/** Outfield padded wall with seams, subtle sponsor-style stars/stripes, distance markers, and yellow HR rail. */
vec3 outfieldWall(vec3 pf, float ang) {
    float ny = clamp(pf.y / uFenceH, 0.0, 1.0);
    // Vertical cushion pads with soft 3D pillow shading.
    float padU = fract(ang * 140.0);
    float seam = smoothstep(0.0, 0.08, padU) * smoothstep(1.0, 0.92, padU);
    float pillow = 0.88 + 0.16 * sin(padU * PI);
    vec3 wallGreen = vec3(0.06, 0.33, 0.21) * pillow * (0.72 + 0.28 * seam);

    // Subtle sunlit top-to-bottom wall gradient + warning-track ground AO.
    wallGreen *= 0.72 + 0.32 * smoothstep(0.0, 0.45, ny);

    // Cheerful stadium wall stripe accent & emblem panels outside the center-field batter's eye.
    if (abs(ang) > 0.027) {
        float stripe = smoothstep(0.16, 0.20, ny) * (1.0 - smoothstep(0.24, 0.28, ny));
        wallGreen = mix(wallGreen, vec3(0.92, 0.86, 0.64) * 0.75, stripe * 0.55);
        // Subtle blue/red kid-friendly banner blocks every few pads.
        float panelIdx = floor(ang * 28.0);
        float panelF = fract(ang * 28.0);
        if (ny > 0.32 && ny < 0.74 && panelF > 0.12 && panelF < 0.88) {
            float pick = hash12(vec2(panelIdx, 7.0));
            vec3 bannerCol = pick < 0.33 ? vec3(0.12, 0.28, 0.58) : pick < 0.66 ? vec3(0.68, 0.16, 0.20) : vec3(0.14, 0.44, 0.36);
            wallGreen = mix(wallGreen, bannerCol * (0.85 + 0.15 * seam), 0.75);
            // Crisp golden diamond emblem in the center of each banner panel.
            vec2 sp = vec2((panelF - 0.5) * 2.6, (ny - 0.53) * 4.2);
            float diamond = 1.0 - smoothstep(0.24, 0.32, abs(sp.x) + abs(sp.y));
            wallGreen = mix(wallGreen, vec3(1.0, 0.88, 0.35), diamond * 0.82);
        }
    }

    // Bright glossy yellow Home Run rail along the top of the wall.
    float rail = smoothstep(0.87, 0.92, ny);
    vec3 railCol = mix(vec3(0.95, 0.76, 0.08), vec3(1.0, 0.96, 0.55), smoothstep(0.91, 0.98, ny));
    return mix(wallGreen, railCol, rail);
}

/** Two-tier stadium bowl: ivy batter's eye, glowing LED ribbon board, animated crowd, and upper deck. */
vec3 stands(vec3 p, float ang) {
    float h = p.y - uFenceH;
    float maxH = STANDS_DEPTH * STANDS_SLOPE;
    float nh = clamp(h / maxH, 0.0, 1.0);

    // Center-field batter's eye: deep forest-green ivy hedge so every pitch pops cleanly!
    if (abs(ang) < 0.027 && nh < 0.66) {
        float leaf = fbm2(vec2(ang * 420.0, h * 1.4), 3) * 0.5 + 0.5;
        vec3 ivy = mix(vec3(0.03, 0.16, 0.10), vec3(0.08, 0.29, 0.16), leaf);
        float border = smoothstep(0.0245, 0.027, abs(ang)) + smoothstep(0.62, 0.66, nh);
        ivy = mix(ivy, vec3(0.12, 0.15, 0.22), clamp(border, 0.0, 1.0));
        return ivy * (0.85 + 0.2 * nh);
    }

    // Center-field Jumbotron scoreboard seated cleanly on top of the batter's eye!
    if (abs(ang) < 0.029 && nh >= 0.66) {
        vec2 jp = vec2(ang / 0.029, (nh - 0.66) / 0.34); // x in [-1, 1], y in [0, 1]
        vec3 frameCol = vec3(0.10, 0.14, 0.22);
        // Inner glowing LED display screen.
        if (abs(jp.x) < 0.91 && jp.y > 0.10 && jp.y < 0.90) {
            vec2 sp = vec2(jp.x / 0.91, (jp.y - 0.10) / 0.80); // x in [-1, 1], y in [0, 1]
            vec3 screen = mix(vec3(0.04, 0.08, 0.18), vec3(0.08, 0.16, 0.32), sp.y);
            // Glowing mini baseball diamond emblem on the left side of the board.
            vec2 dp = vec2((sp.x + 0.68) * 3.8, (sp.y - 0.42) * 2.3);
            float diaOutline = smoothstep(0.42, 0.36, abs(abs(dp.x) + abs(dp.y) - 0.55));
            screen = mix(screen, vec3(0.45, 0.92, 0.52), diaOutline * 0.75);
            // Animated stadium equalizer / score bars across the center-right.
            if (sp.x > -0.35 && sp.y < 0.76) {
                float uBar = (sp.x + 0.35) / 1.35 * 10.0;
                float colIdx = floor(uBar);
                float barH = 0.22 + 0.44 * (0.5 + 0.5 * sin(uTime * 3.2 + colIdx * 1.15));
                float bar = step(sp.y, barH) * step(0.22, fract(uBar));
                vec3 barCol = mix(vec3(0.22, 0.78, 1.0), vec3(1.0, 0.86, 0.25), clamp(sp.y * 1.2 + uCelebrate, 0.0, 1.0));
                screen = mix(screen, barCol, bar * (0.65 + 0.35 * uCelebrate));
            }
            // Bright golden marquee header stripe along top of screen.
            if (sp.y > 0.80) {
                float bulbs = 0.82 + 0.18 * sin(sp.x * 42.0 - uTime * 8.0);
                screen = vec3(1.0, 0.82, 0.22) * bulbs;
            }
            // Celebration golden starburst flash across the Jumbotron on Home Runs!
            if (uCelebrate > 0.01) {
                float pulse = 0.5 + 0.5 * sin(uTime * 18.0 + sp.x * 7.0);
                screen += vec3(1.0, 0.86, 0.28) * uCelebrate * (0.35 + 0.45 * pulse);
            }
            return screen;
        }
        // Crisp thin metallic bezel + golden LED accent pinstripe around the frame.
        float innerRim = (abs(jp.x) > 0.91 && abs(jp.x) < 0.955 && jp.y > 0.06 && jp.y < 0.94)
                      || ((jp.y <= 0.10 && jp.y > 0.055 || jp.y >= 0.90 && jp.y < 0.945) && abs(jp.x) < 0.955) ? 1.0 : 0.0;
        return mix(frameCol, vec3(0.98, 0.84, 0.32), innerRim * (0.55 + 0.45 * uCelebrate));
    }

    // Glowing animated LED Ribbon Board separating the Lower Bowl and Upper Deck!
    if (nh > 0.52 && nh < 0.59) {
        float ry = (nh - 0.52) / 0.07;
        // Concrete fascia lip above and below the LED strip.
        if (ry < 0.14 || ry > 0.86) return vec3(0.75, 0.78, 0.84) * 0.78;
        float scroll = fract(ang * 14.0 - uTime * (0.35 + uCelebrate * 1.8));
        vec3 baseRibbon = mix(vec3(0.08, 0.22, 0.58), vec3(0.16, 0.58, 0.92), smoothstep(0.2, 0.8, sin(scroll * TAU) * 0.5 + 0.5));
        float accent = smoothstep(0.42, 0.50, scroll) * (1.0 - smoothstep(0.54, 0.62, scroll));
        vec3 led = mix(baseRibbon, vec3(1.0, 0.86, 0.25), accent);
        if (uCelebrate > 0.01) {
            vec3 rainbow = 0.55 + 0.45 * cos(uTime * 12.0 + ang * 40.0 + vec3(0.0, 2.0, 4.0));
            led = mix(led, rainbow * 1.35, uCelebrate * 0.85);
        }
        // Subtle LED dot grid shimmer.
        led *= 0.88 + 0.12 * sin(ang * 900.0);
        return led;
    }

    // Fans in rows of seats: smoother rounded silhouettes + lively stadium wave & HR celebration jump!
    vec2 cell = vec2(ang * 340.0, h / 0.92);
    vec2 id = floor(cell);
    vec2 f = fract(cell);
    float fw = max(fwidth(cell.x), fwidth(cell.y));
    vec3 seat = vec3(0.11, 0.18, 0.38) * (0.82 + 0.22 * f.y);
    float filled = step(0.24, hash12(id));
    float hue = hash12(id + 17.0);
    vec3 shirt = hue < 0.34 ? vec3(0.88, 0.18, 0.22)
               : hue < 0.54 ? vec3(0.96, 0.96, 0.98)
               : hue < 0.72 ? vec3(0.18, 0.44, 0.92)
               : hue < 0.86 ? vec3(0.98, 0.76, 0.18)
               : vec3(0.22, 0.72, 0.46);
    float tone = hash12(id + 23.0);
    vec3 skin = mix(vec3(0.98, 0.80, 0.64), vec3(0.46, 0.29, 0.19), tone);

    float wave = exp(-pow(mod(ang * 8.0 - uTime * 0.95, 22.0) - 11.0, 2.0) * 0.5);
    float cheerHop = uCelebrate * 0.22 * abs(sin(uTime * 11.0 + id.x * 2.1 + id.y));
    float lift = 0.17 * wave + cheerHop + 0.025 * sin(uTime * 3.8 + id.x * 1.7 + id.y);

    // Rounded shoulders & head.
    float body = 1.0 - smoothstep(0.26, 0.34, length((f - vec2(0.5, 0.28 + lift)) * vec2(0.95, 0.85)));
    float head = 1.0 - smoothstep(0.13, 0.19, length(f - vec2(0.5, 0.66 + lift)));
    vec3 col = seat;
    col = mix(col, shirt, body * filled);
    col = mix(col, skin, head * filled);

    // Distance anti-aliasing into smooth crowd average color.
    vec3 avg = mix(seat, mix(shirt, skin, 0.24), filled * 0.6);
    col = mix(col, avg, smoothstep(0.22, 0.58, fw));

    // Concrete section aisles with subtle steps.
    float aisle = step(0.968, fract(ang * 12.0));
    col = mix(col, vec3(0.62, 0.64, 0.68) * (0.85 + 0.15 * f.y), aisle * 0.82);

    // Upper-deck overhang shadow just under the ribbon board & roof canopy shadow at the top.
    float underDeck = 1.0 - 0.25 * smoothstep(0.42, 0.52, nh) * step(nh, 0.52);
    float roofShade = 0.72 + 0.28 * smoothstep(1.0, 0.58, nh);
    col *= underDeck * roofShade;
    return col;
}

/** Stadium roof canopy, fluttering team pennants, and iconic floodlight towers rising into the sky! */
vec3 addStadiumSkyline(vec3 skyCol, vec3 d, vec3 pr, float ang, float topY) {
    vec3 col = skyCol;

    // 1. Distant rolling green hills peeking softly behind the outer stadium rim.
    float hillH = topY + 2.5 + 3.2 * sin(ang * 18.0 + 0.7) + 1.8 * cos(ang * 33.0);
    if (pr.y > topY && pr.y < hillH) {
        vec3 hillCol = mix(vec3(0.26, 0.48, 0.32), vec3(0.48, 0.66, 0.76), 0.42);
        col = mix(col, hillCol, smoothstep(hillH, hillH - 1.2, pr.y));
    }

    // 2. Architectural stadium roof fascia & steel rim.
    float rimY = topY + 2.3;
    if (pr.y > topY && pr.y < rimY) {
        float ny = (pr.y - topY) / 2.3;
        float truss = 0.86 + 0.14 * step(0.15, fract(ang * 48.0));
        vec3 rim = mix(vec3(0.70, 0.74, 0.80), vec3(0.94, 0.96, 0.99), smoothstep(0.0, 0.75, ny)) * truss;
        // Thin team-blue trim stripe along the fascia.
        if (ny > 0.32 && ny < 0.52) rim = vec3(0.16, 0.34, 0.68);
        col = rim;
    }

    // 3. Colorful triangular pennants fluttering in the breeze along the stadium roofline!
    float flagBase = rimY;
    float flagTop = rimY + 2.4;
    if (pr.y >= flagBase && pr.y <= flagTop + 0.4) {
        float nFlags = 36.0;
        float fu = fract(ang * nFlags);
        float fid = floor(ang * nFlags);
        float fy = (pr.y - flagBase) / (flagTop - flagBase);
        // Flagpole.
        if (abs(fu - 0.5) < 0.025 && fy < 1.0) {
            col = vec3(0.85, 0.88, 0.92);
        } else if (fu > 0.5 && fu < 0.94 && fy > 0.42 && fy < 0.98) {
            // Triangular pennant waving with wind sine!
            float wave = sin(uTime * 5.5 + fid * 1.7 + (fu - 0.5) * 10.0) * 0.05;
            float along = (fu - 0.5) / 0.44;
            float halfSpan = (1.0 - along) * 0.26;
            if (abs((fy - 0.70) - wave) < halfSpan) {
                float p = mod(fid, 3.0);
                vec3 fCol = p < 0.5 ? vec3(0.94, 0.22, 0.24) : p < 1.5 ? vec3(1.0, 0.82, 0.18) : vec3(0.20, 0.55, 0.96);
                col = fCol * (0.9 + 0.1 * cos((fu - 0.5) * 14.0));
            }
        }
    }

    // 4. Four iconic Stadium Floodlight Towers rising proudly into the blue sky!
    float towers[4];
    towers[0] = -0.105;
    towers[1] = -0.046;
    towers[2] =  0.046;
    towers[3] =  0.105;
    float towerTop = topY + 13.5;
    for (int i = 0; i < 4; i++) {
        float da = ang - towers[i];
        // Metallic support mast.
        if (abs(da) < 0.0022 && pr.y > topY && pr.y < towerTop - 1.5) {
            col = mix(vec3(0.55, 0.60, 0.68), vec3(0.82, 0.86, 0.92), smoothstep(-0.0022, 0.001, da));
        }
        // Rectangular floodlight bank housing + glowing halogen bulbs!
        float bankW = 0.014;
        float bankY0 = towerTop - 3.0;
        float bankY1 = towerTop + 0.8;
        if (abs(da) < bankW && pr.y > bankY0 && pr.y < bankY1) {
            vec2 buv = vec2((da + bankW) / (2.0 * bankW), (pr.y - bankY0) / (bankY1 - bankY0));
            vec3 housing = vec3(0.20, 0.24, 0.30);
            vec2 bulbCell = fract(buv * vec2(7.0, 3.0));
            float bulb = 1.0 - smoothstep(0.18, 0.38, length(bulbCell - 0.5));
            col = mix(housing, vec3(1.0, 0.98, 0.88) * (1.2 + 0.4 * uCelebrate), bulb);
        }
        // Soft sunlit bloom halo around each floodlight bank!
        vec2 haloD = vec2(da * 42.0, (pr.y - (towerTop - 1.1)) * 0.28);
        float halo = exp(-dot(haloD, haloD) * 0.65);
        col += vec3(1.0, 0.96, 0.82) * halo * (0.28 + 0.25 * uCelebrate);
    }

    return col;
}

void main() {
    vec2 ndc = vUv * 2.0 - 1.0;
    vec3 d = normalize(uCamFwd + ndc.x * uAspect * uTanHalfFov * uCamRight + ndc.y * uTanHalfFov * uCamUp);
    vec3 o = uCamPos;
    vec3 col;

    // Precompute cylinder intersection at the outfield fence (also used for foul poles!).
    vec2 oxz = o.xz;
    vec2 dxz = d.xz;
    float a = dot(dxz, dxz);
    float b = dot(oxz, dxz);
    float c = dot(oxz, oxz) - uFenceR * uFenceR;
    float disc = b * b - a * c;
    float tf = (-b + sqrt(max(disc, 0.0))) / max(a, 1e-6);
    vec3 pf = o + d * tf;
    float fAng = atan(pf.x, pf.z) / TAU;

    // Ground inside the fence?
    float tg = d.y < -1e-4 ? -o.y / d.y : 1e9;
    vec3 pg = o + d * tg;
    if (tg < 1e8 && length(pg.xz) < uFenceR) {
        col = ground(pg);
        // Subtle warm atmospheric depth haze toward the outfield wall.
        vec3 hazeCol = mix(vec3(0.76, 0.88, 0.98), vec3(0.95, 0.92, 0.84), 0.25);
        col = mix(col, hazeCol, clamp(tg / 280.0, 0.0, 0.28));
    } else {
        if (pf.y < uFenceH && pf.y > -0.5) {
            col = outfieldWall(pf, fAng);
            col = mix(col, vec3(0.76, 0.88, 0.98), clamp(tf / 300.0, 0.0, 0.24));
        } else {
            // Stands: a cone rising away from the fence. Bisection between fence and back row.
            float rBack = uFenceR + STANDS_DEPTH;
            float c2 = dot(oxz, oxz) - rBack * rBack;
            float tb = (-b + sqrt(max(b * b - a * c2, 0.0))) / max(a, 1e-6);
            float lo = tf, hi = tb;
            bool hit = false;
            float topY = uFenceH + STANDS_DEPTH * STANDS_SLOPE;
            vec3 pend = o + d * tb;
            if (pend.y <= topY) {
                hit = true;
                for (int i = 0; i < 12; i++) {
                    float tm = 0.5 * (lo + hi);
                    vec3 pm = o + d * tm;
                    float surf = uFenceH + (length(pm.xz) - uFenceR) * STANDS_SLOPE;
                    if (pm.y > surf) lo = tm; else hi = tm;
                }
            }
            if (hit) {
                vec3 ps = o + d * hi;
                col = stands(ps, atan(ps.x, ps.z) / TAU);
                col = mix(col, vec3(0.74, 0.86, 0.98), clamp(hi / 420.0, 0.0, 0.22));
            } else {
                col = sky(d);
                col = addStadiumSkyline(col, d, pend, atan(pend.x, pend.z) / TAU, topY);
            }
        }
    }

    // Classic Yellow Foul Poles at +/- 45 deg (fAng = +/- 0.125) rising above the outfield fence!
    if (tf < tg && pf.y >= 0.0 && pf.y < uFenceH + 17.0) {
        float distPole = min(abs(fAng - 0.125), abs(fAng + 0.125));
        if (distPole < 0.0014) {
            float poleShade = 0.82 + 0.25 * cos(distPole / 0.0014 * 1.5);
            col = vec3(1.0, 0.88, 0.12) * poleShade;
        } else if (distPole < 0.0045 && pf.y > uFenceH) {
            // Fair-side yellow mesh wing on each foul pole.
            float fairSide = (fAng > 0.0 ? step(fAng, 0.125) : step(-0.125, fAng));
            float mesh = step(0.5, fract(pf.y * 2.5)) * 0.5 + 0.5;
            col = mix(col, vec3(1.0, 0.88, 0.15), fairSide * 0.38 * mesh);
        }
    }

    // Subtle celebratory golden sky/stadium warmth on Home Runs + gentle cinematic vignette.
    col += vec3(0.08, 0.05, 0.0) * uCelebrate;
    float v = 1.0 - 0.14 * dot(ndc * vec2(0.7, 1.0), ndc * vec2(0.7, 1.0));
    fragColor = vec4(clamp(col * v, 0.0, 1.0), 1.0);
}
