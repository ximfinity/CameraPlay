#version 300 es
precision highp float;
#include "noise.glsl"

// SUPER GOALIE 3D — AAA ray-traced twilight championship soccer stadium!
// Looking out from the goal mouth across a lush mowed penalty box with crisp white chalk lines,
// real-time ball shadow, glowing LED perimeter boards, multi-tier cheering stadium stands,
// towering floodlight beams cutting through the twilight sky, and celebration flash.
// Camera basis matches Camera3D.kt so 3D projected balls, striker, and gloves align cleanly.

in vec2 vUv;
out vec4 fragColor;

uniform float uTime;
uniform vec3 uCamPos;
uniform vec3 uCamRight;
uniform vec3 uCamUp;
uniform vec3 uCamFwd;
uniform float uTanHalfFov;
uniform float uAspect;
uniform vec4 uBall;        // xyz position of soccer ball, w = visible
uniform float uCelebrate;  // 0..1 stadium cheer & floodlight flash on epic saves
uniform float uGoalFlash;  // 0..1 red goal-conceded pulse

const float PI = 3.14159265;
const float PITCH_LEN = 38.0;

float hash(vec2 p) { return hash12(p); }
float valueNoise(vec2 p) { return 0.5 + 0.5 * snoise(p); }
float fbm(vec2 p) { return clamp(0.5 + 0.5 * fbm2(p, 4), 0.0, 1.0); }

vec3 aces(vec3 x) {
    return clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
}

// Twilight Champions-League stadium sky + 4 towering volumetric floodlight shafts!
vec3 sky(vec3 rd) {
    float h = clamp(rd.y, 0.0, 1.0);
    vec3 horiz = vec3(0.45, 0.32, 0.56);
    vec3 mid   = vec3(0.14, 0.22, 0.48);
    vec3 zen   = vec3(0.05, 0.09, 0.24);
    vec3 col = mix(horiz, mid, smoothstep(0.0, 0.32, h));
    col = mix(col, zen, smoothstep(0.28, 0.92, h));

    // Soft sunset glow band near the horizon & dramatic clouds.
    col += vec3(0.75, 0.40, 0.28) * exp(-abs(rd.y - 0.05) * 10.0) * 0.45;
    float c = fbm(rd.xz / max(rd.y + 0.22, 0.18) * 1.1 + vec2(uTime * 0.015, 0.0));
    col = mix(col, vec3(0.68, 0.56, 0.72), smoothstep(0.48, 0.84, c) * smoothstep(0.04, 0.35, h) * 0.38);

    // 4 towering stadium floodlight towers casting volumetric cones!
    for (int i = 0; i < 4; i++) {
        float fi = float(i);
        float tx = (fi < 1.5) ? (-0.72 + fi * 0.44) : (0.28 + (fi - 2.0) * 0.44);
        vec2 lamp = vec2(tx, 0.42 + 0.04 * mod(fi, 2.0));
        vec2 p = vec2(rd.x / max(rd.z, 0.15), rd.y / max(rd.z, 0.15));
        float d = length(p - lamp);
        // Blazing stadium lamp bank + starburst glare.
        col += vec3(1.0, 0.96, 0.84) * exp(-d * 18.0) * (1.2 + 0.5 * uCelebrate);
        col += vec3(1.0, 0.92, 0.72) * exp(-d * 4.5) * (0.28 + 0.22 * uCelebrate);
        // Volumetric light shaft angling down toward the penalty spot.
        vec2 beamDir = normalize(vec2(-tx * 0.55, -0.82));
        vec2 rel = p - lamp;
        float proj = dot(rel, beamDir);
        if (proj > 0.0) {
            float perp = length(rel - beamDir * proj);
            float cone = exp(-perp * (10.0 / (0.18 + proj * 0.9))) * exp(-proj * 1.8);
            col += vec3(0.95, 0.94, 0.82) * cone * (0.14 + 0.12 * uCelebrate);
        }
    }
    return col;
}

// Stadium stands + glowing animated LED ad ribbon wrapping behind the pitch.
vec3 traceStands(vec3 ro, vec3 rd, float maxT) {
    if (rd.z < 0.05) return vec3(0.0);
    // Curved bowl back wall at z ~ PITCH_LEN + 6.0.
    float tWall = (PITCH_LEN - ro.z) / rd.z;
    if (tWall <= 0.1 || tWall >= maxT) return vec3(0.0);
    vec3 p = ro + rd * tWall;
    if (p.y < 0.0 || p.y > 16.5) return vec3(0.0);

    float fog = exp(-tWall * 0.008);
    // 1. Lower glowing LED perimeter ribbon board (y = 0..1.5 m).
    if (p.y < 1.55) {
        float scroll = fract(p.x * 0.14 - uTime * 0.45);
        vec3 ledA = mix(vec3(0.10, 0.85, 0.98), vec3(1.0, 0.86, 0.22), uCelebrate);
        vec3 ledB = vec3(0.12, 0.25, 0.65);
        float chev = smoothstep(0.35, 0.42, scroll) * smoothstep(0.75, 0.68, scroll);
        vec3 led = mix(ledB, ledA, chev) * (1.1 + 0.5 * uCelebrate);
        return mix(vec3(0.25, 0.24, 0.38), led, fog);
    }

    // 2. Two-tier packed championship bowl with organic spectator silhouettes, aisles & flashes!
    float tier = step(8.2, p.y);
    float rowScale = mix(1.35, 1.55, tier);
    float seatScale = mix(1.35, 1.65, tier);
    float rowY = fract(p.y * rowScale);
    float seatX = fract(p.x * seatScale);
    vec2 cell = vec2(floor(p.x * seatScale), floor(p.y * rowScale));
    float h = hash(cell);
    float h2 = hash(cell + vec2(17.3, 4.9));
    float wave = sin(p.x * 0.24 - uTime * (4.2 + 4.5 * uCelebrate) + floor(p.y) * 0.35);
    float bounce = (0.5 + 0.5 * wave) * (0.14 + 0.26 * uCelebrate);

    // Stepped concrete risers + bright vertical aisle stairways every 12 m!
    float aisle = smoothstep(0.75, 0.35, abs(mod(p.x + 6.0, 12.0) - 6.0));
    float stepLine = smoothstep(0.0, 0.16, rowY) * smoothstep(1.0, 0.86, rowY);
    vec3 concrete = mix(vec3(0.09, 0.11, 0.18), vec3(0.17, 0.20, 0.29), stepLine * 0.7 + aisle * 0.45);
    // Warm recessed stair lights along the aisles.
    concrete += vec3(0.95, 0.82, 0.45) * aisle * smoothstep(0.18, 0.04, rowY) * 0.35;

    // Organic rounded spectator silhouette (shoulders + head), suppressed inside aisle walkways.
    vec2 q = vec2((seatX - 0.5) + (h2 - 0.5) * 0.22, rowY - bounce);
    float head = smoothstep(0.20, 0.11, length(vec2(q.x * 1.15, (q.y - 0.68) * 1.25)));
    float torso = smoothstep(0.36, 0.22, length(vec2(q.x * 0.92, (q.y - 0.34) * 1.15)));
    float occupied = step(0.12, h2) * (1.0 - aisle);

    // Rich realistic stadium crowd palette (slightly muted by stadium distance haze).
    vec3 jersey = (h < 0.24) ? vec3(0.86, 0.18, 0.22)
                : (h < 0.48) ? vec3(0.18, 0.46, 0.88)
                : (h < 0.66) ? vec3(0.92, 0.76, 0.22)
                : (h < 0.84) ? vec3(0.86, 0.88, 0.92)
                : vec3(0.18, 0.72, 0.42);
    vec3 skin = mix(vec3(0.86, 0.68, 0.54), vec3(0.48, 0.32, 0.24), fract(h * 11.7));
    float depthShade = mix(0.68, 1.05, smoothstep(1.5, 13.5, p.y));
    vec3 fanCol = mix(jersey, skin, head * 0.85) * depthShade * (0.72 + 0.35 * uCelebrate);
    vec3 stand = mix(concrete, fanCol, clamp(max(head, torso) * occupied * 0.92, 0.0, 1.0));

    // Twinkling circular spectator camera flashes across the crowd!
    float flashTick = floor(uTime * 6.0 + h * 40.0);
    float flash = step(0.994 - 0.012 * uCelebrate, hash(cell + vec2(flashTick, 1.0)));
    float flashDot = smoothstep(0.30, 0.03, length(vec2(seatX - 0.5, rowY - 0.55)));
    stand += vec3(1.0, 0.98, 0.90) * flash * flashDot * 1.45;

    // Upper-tier illuminated fascia ribbon + glass VIP boxes at y = 7.7..8.7.
    if (abs(p.y - 8.2) < 0.48) {
        float ledRun = 0.5 + 0.5 * sin(p.x * 0.35 - uTime * 3.5);
        vec3 ribbon = mix(vec3(0.08, 0.75, 0.98), vec3(1.0, 0.82, 0.22), ledRun * 0.65 + uCelebrate * 0.35);
        stand = mix(vec3(0.06, 0.08, 0.14), ribbon * 1.05, smoothstep(0.48, 0.24, abs(p.y - 8.2)));
    }
    // Sweeping stadium roof truss canopy overhang at y > 14.3.
    if (p.y > 14.3) {
        float truss = smoothstep(0.12, 0.04, abs(fract(p.x * 0.22) - 0.5));
        float lipLight = exp(-abs(p.y - 14.5) * 4.5) * 0.45;
        stand = vec3(0.07, 0.09, 0.15) + vec3(0.22, 0.28, 0.40) * truss + vec3(0.85, 0.92, 1.0) * lipLight;
    }
    // Soft twilight stadium atmospheric haze blending crowd smoothly into distance.
    float haze = 0.24 + 0.16 * smoothstep(2.0, 14.0, p.y);
    return mix(stand, vec3(0.18, 0.22, 0.38), haze * (1.0 - fog * 0.35));
}

void main() {
    vec2 ndc = vUv * 2.0 - 1.0;
    vec3 rd = normalize(uCamFwd + ndc.x * uAspect * uTanHalfFov * uCamRight + ndc.y * uTanHalfFov * uCamUp);

    vec3 col = sky(rd);
    float maxT = 120.0;

    // Intersect stadium grass pitch at y = 0.0!
    if (rd.y < -0.002) {
        float tg = -uCamPos.y / rd.y;
        if (tg > 0.1 && tg < maxT) {
            vec3 p = uCamPos + rd * tg;
            if (p.z < PITCH_LEN) {
                float fog = exp(-tg * 0.011);
                // Mowed championship stripes (every 3.5 m) + fine turf blade texture.
                float stripe = step(0.0, sin(p.z * (PI / 3.5)));
                float blade = valueNoise(p.xz * 4.5) * 0.07 + valueNoise(p.xz * 16.0) * 0.03;
                vec3 grassA = vec3(0.11, 0.48, 0.17);
                vec3 grassB = vec3(0.15, 0.56, 0.21);
                vec3 turf = mix(grassA, grassB, stripe) + vec3(blade * 0.5, blade, blade * 0.4);

                // Stadium floodlight illumination gradient across the penalty box!
                float boxLight = 0.85 + 0.32 * exp(-length(p.xz - vec2(0.0, 10.5)) * 0.08);
                turf *= boxLight * (1.0 + 0.18 * uCelebrate);

                // Crisp painted white chalk lines!
                float lineW = 0.11;
                // Goal line (z = 0.0)
                float chalk = smoothstep(lineW, lineW * 0.35, abs(p.z));
                // 6-yard box (|x| <= 5.5, z = 5.5)
                if (abs(p.x) <= 5.6 && abs(p.z - 5.5) < lineW) chalk = max(chalk, 1.0);
                if (p.z >= 0.0 && p.z <= 5.6 && abs(abs(p.x) - 5.5) < lineW) chalk = max(chalk, 1.0);
                // 18-yard penalty box (|x| <= 12.5, z = 16.5)
                if (abs(p.x) <= 12.6 && abs(p.z - 16.5) < lineW) chalk = max(chalk, 1.0);
                if (p.z >= 0.0 && p.z <= 16.6 && abs(abs(p.x) - 12.5) < lineW) chalk = max(chalk, 1.0);
                // Penalty spot (0, 11.0) & penalty D-arc!
                float spotD = length(p.xz - vec2(0.0, 11.0));
                chalk = max(chalk, smoothstep(0.22, 0.12, spotD));
                if (p.z > 16.5) {
                    chalk = max(chalk, smoothstep(lineW, lineW * 0.35, abs(spotD - 6.8)));
                }
                turf = mix(turf, vec3(0.95, 0.97, 0.96), clamp(chalk, 0.0, 0.92));

                // Real-time soft ground contact shadow under the flying soccer ball!
                if (uBall.w > 0.5) {
                    float bd = length(p.xz - uBall.xz);
                    float shadowR = 0.32 + uBall.y * 0.14;
                    float sh = exp(-(bd * bd) / max(shadowR * shadowR, 0.02)) * exp(-uBall.y * 0.32);
                    turf *= (1.0 - 0.58 * sh);
                }

                col = mix(vec3(0.24, 0.25, 0.38), turf, fog);
                maxT = tg;
            }
        }
    }

    // Stadium stands behind the pitch.
    vec3 stands = traceStands(uCamPos, rd, maxT);
    if (length(stands) > 0.001) {
        col = stands;
    }

    // Subtle celebration golden burst or goal-conceded red vignette!
    float edgeVig = smoothstep(0.45, 1.25, length(ndc));
    col += vec3(0.25, 0.95, 0.55) * edgeVig * uCelebrate * 0.32;
    col += vec3(1.0, 0.15, 0.18) * edgeVig * uGoalFlash * 0.55;

    float vig = 1.0 - 0.20 * dot(ndc * vec2(0.85, 0.9), ndc * vec2(0.85, 0.9));
    col = aces(col * vig * 1.12);
    fragColor = vec4(col, 1.0);
}
