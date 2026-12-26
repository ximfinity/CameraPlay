#version 300 es
precision highp float;
#include "noise.glsl"

// DRAGON KNIGHT 3D — AAA ray-traced enchanted twilight medieval castle courtyard!
// Wet flagstone cobblestones with warm flickering torchlight pools, glowing golden rune defense
// ring, crenelated castle battlements, twin watchtowers, arched iron portcullis, glowing full
// moon & swirling violet-amber clouds, drifting fire embers, and live Dragon Fire / Rune Shield
// ambient lighting. Camera basis matches Camera3D.kt for exact 3D sprite projection.

in vec2 vUv;
out vec4 fragColor;

uniform float uTime;
uniform vec3 uCamPos;
uniform vec3 uCamRight;
uniform vec3 uCamUp;
uniform vec3 uCamFwd;
uniform float uTanHalfFov;
uniform float uAspect;
uniform float uFire;      // 0..1 dragon breath / fireball ambient glow
uniform float uShield;    // 0..1 azure Aegis Shield active glow
uniform float uDamage;    // 0..1 red hit vignette

const float PI = 3.14159265;
const float WALL_Z = 22.0;
const float SIDE_X = 7.2;

float hash(vec2 p) { return hash12(p); }
float valueNoise(vec2 p) { return 0.5 + 0.5 * snoise(p); }
float fbm(vec2 p) { return clamp(0.5 + 0.5 * fbm2(p, 4), 0.0, 1.0); }

vec3 aces(vec3 x) {
    return clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
}

// Stone masonry pattern with beveled mortar seams & weathered color variation.
vec3 stoneWall(vec2 uv, float warmLight) {
    vec2 g = uv * vec2(0.85, 1.45);
    float row = floor(g.y);
    g.x += mod(row, 2.0) * 0.5;
    vec2 f = fract(g);
    vec2 cell = floor(g);
    float mortar = smoothstep(0.04, 0.10, min(min(f.x, 1.0 - f.x), min(f.y, 1.0 - f.y)));
    float n = hash(cell) * 0.16 + valueNoise(uv * 3.5) * 0.12;
    vec3 base = vec3(0.20, 0.18, 0.25) + vec3(n * 0.85, n * 0.78, n * 0.95);
    vec3 stone = mix(vec3(0.07, 0.06, 0.10), base, mortar);
    // Warm flickering orange torchlight + subtle dragon fire wash!
    vec3 torchCol = vec3(1.0, 0.56, 0.18) * (warmLight + uFire * 0.35);
    return stone * (vec3(0.55, 0.55, 0.78) + torchCol);
}

// Dramatic enchanted twilight sky, luminous full moon, aurora clouds, and drifting embers!
vec3 sky(vec3 rd) {
    float h = clamp(rd.y, 0.0, 1.0);
    vec3 horiz = mix(vec3(0.42, 0.18, 0.44), vec3(0.75, 0.28, 0.16), uFire * 0.55);
    vec3 mid   = vec3(0.16, 0.11, 0.34);
    vec3 zen   = vec3(0.05, 0.05, 0.16);
    vec3 col = mix(horiz, mid, smoothstep(0.0, 0.35, h));
    col = mix(col, zen, smoothstep(0.30, 0.95, h));

    // Luminous silver-gold full moon in the upper-left sky!
    vec3 moonDir = normalize(vec3(-0.34, 0.44, 0.83));
    float md = max(dot(rd, moonDir), 0.0);
    col += vec3(0.65, 0.72, 1.0) * pow(md, 16.0) * 0.45;
    col += vec3(1.0, 0.96, 0.84) * smoothstep(0.9965, 0.9985, md) * 1.45;

    // Swirling twilight clouds lit from below by castle torches & dragon fire!
    float c = fbm(rd.xz / max(rd.y + 0.22, 0.18) * 1.15 + vec2(uTime * 0.02, -uTime * 0.01));
    vec3 cloudCol = mix(vec3(0.58, 0.26, 0.48), vec3(0.95, 0.48, 0.22), uFire * 0.65 + (1.0 - h) * 0.35);
    col = mix(col, cloudCol, smoothstep(0.46, 0.84, c) * smoothstep(0.04, 0.38, h) * 0.45);

    // Crisp circular twinkling night stars.
    if (rd.y > 0.14) {
        vec2 sg = rd.xy * 78.0;
        vec2 sc = floor(sg);
        vec2 sf = fract(sg) - 0.5;
        float sh = hash(sc);
        if (sh > 0.962) {
            vec2 jit = vec2(hash(sc + 4.3), hash(sc + 11.9)) * 0.48 - 0.24;
            float star = smoothstep(0.20, 0.03, length(sf - jit));
            float tw = 0.55 + 0.45 * sin(uTime * 4.0 + sh * 35.0);
            col += vec3(0.92, 0.96, 1.0) * star * tw * smoothstep(0.14, 0.42, rd.y) * 1.05;
        }
    }
    return col;
}

// Flickering golden wall torch flame glow at world point [p] relative to torch [tPos].
vec3 torchGlow(vec3 p, vec3 tPos) {
    float flick = 0.86 + 0.14 * sin(uTime * 19.0 + tPos.x * 3.0) * cos(uTime * 13.0 + tPos.z);
    float d = length(p - tPos);
    vec3 flame = vec3(1.0, 0.78, 0.28) * exp(-d * 4.8) * 1.5;
    vec3 halo  = vec3(1.0, 0.45, 0.12) * exp(-d * 1.15) * 0.65;
    return (flame + halo) * flick;
}

void main() {
    vec2 ndc = vUv * 2.0 - 1.0;
    vec3 rd = normalize(uCamFwd + ndc.x * uAspect * uTanHalfFov * uCamRight + ndc.y * uTanHalfFov * uCamUp);

    vec3 col = sky(rd);
    float maxT = 100.0;
    float flick = 0.88 + 0.12 * sin(uTime * 17.0);

    // 1. Intersect wet flagstone castle courtyard floor at y = 0.0!
    if (rd.y < -0.002) {
        float tf = -uCamPos.y / rd.y;
        if (tf > 0.1 && tf < maxT) {
            vec3 p = uCamPos + rd * tf;
            if (p.z < WALL_Z && abs(p.x) < SIDE_X + 0.4) {
                float fog = exp(-tf * 0.018);
                // Cobblestone grid with staggered flagstones + mossy mortar.
                vec2 cg = p.xz * vec2(0.85, 0.85);
                cg.x += mod(floor(cg.y), 2.0) * 0.5;
                vec2 cf = fract(cg);
                vec2 cc = floor(cg);
                float seam = smoothstep(0.04, 0.11, min(min(cf.x, 1.0 - cf.x), min(cf.y, 1.0 - cf.y)));
                float varN = hash(cc) * 0.14 + valueNoise(p.xz * 2.4) * 0.09;
                vec3 stone = vec3(0.18, 0.17, 0.22) + vec3(varN * 0.7, varN * 0.75, varN * 0.9);
                vec3 floorCol = mix(vec3(0.06, 0.09, 0.07), stone, seam);

                // Warm torchlight pools from the 4 wall torches + royal carpet runner down the center!
                float carpet = smoothstep(1.65, 1.45, abs(p.x));
                float goldTrim = smoothstep(0.14, 0.05, abs(abs(p.x) - 1.38));
                vec3 runner = mix(vec3(0.48, 0.08, 0.14), vec3(0.92, 0.72, 0.22), goldTrim);
                floorCol = mix(floorCol, runner, carpet * 0.72 * seam);

                float torchPool =
                    exp(-length(p.xz - vec2(-SIDE_X, 9.5)) * 0.22) +
                    exp(-length(p.xz - vec2( SIDE_X, 9.5)) * 0.22) +
                    exp(-length(p.xz - vec2(-4.2, WALL_Z)) * 0.20) +
                    exp(-length(p.xz - vec2( 4.2, WALL_Z)) * 0.20);
                floorCol *= (vec3(0.55, 0.58, 0.82) + vec3(1.0, 0.58, 0.20) * (torchPool * 0.85 * flick + uFire * 0.45));

                // Glowing enchanted knight defense rune ring at z = 2.6 m!
                float rdRing = length(p.xz - vec2(0.0, 2.6));
                float runeA = exp(-abs(rdRing - 1.85) * 14.0);
                float runeB = exp(-abs(rdRing - 1.45) * 18.0) * (0.5 + 0.5 * sin(atan(p.z - 2.6, p.x) * 12.0 + uTime * 2.5));
                vec3 runeCol = mix(vec3(0.25, 0.82, 1.0), vec3(1.0, 0.86, 0.35), 0.35);
                floorCol += runeCol * (runeA * 0.75 + runeB * 0.55) * (0.65 + 0.65 * uShield);

                // Subtle wet twilight specular sheen on the cobblestones.
                float fres = pow(1.0 - max(dot(-rd, vec3(0.0, 1.0, 0.0)), 0.0), 3.0);
                floorCol += sky(reflect(rd, vec3(0.0, 1.0, 0.0))) * fres * 0.22;

                col = mix(vec3(0.22, 0.14, 0.28), floorCol, fog);
                maxT = tf;
            }
        }
    }

    // 2. Left & right medieval courtyard stone walls with crenelations & flickering torches!
    if (abs(rd.x) > 0.002) {
        float side = sign(rd.x);
        float tw = (side * SIDE_X - uCamPos.x) / rd.x;
        if (tw > 0.1 && tw < maxT) {
            vec3 p = uCamPos + rd * tw;
            if (p.z > 0.0 && p.z < WALL_Z) {
                float battlement = 4.6 + 0.85 * step(0.45, fract(p.z * 0.42));
                if (p.y >= 0.0 && p.y < battlement) {
                    float fog = exp(-tw * 0.018);
                    vec3 tPos = vec3(side * SIDE_X, 3.0, 9.5);
                    float warm = exp(-length(p - tPos) * 0.22) * 1.35 * flick;
                    vec3 wall = stoneWall(vec2(p.z, p.y), warm) + torchGlow(p, tPos);
                    col = mix(vec3(0.22, 0.14, 0.28), wall, fog);
                    maxT = tw;
                }
            }
        }
    }

    // 3. Rear castle fortress wall, twin watchtowers, & arched iron portcullis gate at z = WALL_Z!
    if (rd.z > 0.02) {
        float tb = (WALL_Z - uCamPos.z) / rd.z;
        if (tb > 0.1 && tb < maxT) {
            vec3 p = uCamPos + rd * tb;
            if (abs(p.x) < 16.0 && p.y >= 0.0) {
                // Tall twin watchtowers at |x| = 6.2..9.6, curtain wall with battlements in between.
                float inTower = step(5.8, abs(p.x)) * step(abs(p.x), 10.2);
                float wallH = mix(5.8 + 0.9 * step(0.45, fract(p.x * 0.45)), 10.6 + 0.8 * step(0.45, fract(p.x * 0.6)), inTower);
                if (p.y < wallH) {
                    float fog = exp(-tb * 0.015);
                    vec3 tL = vec3(-4.2, 3.6, WALL_Z);
                    vec3 tR = vec3( 4.2, 3.6, WALL_Z);
                    float warm = (exp(-length(p - tL) * 0.20) + exp(-length(p - tR) * 0.20)) * 1.25 * flick;
                    vec3 wall = stoneWall(p.xy, warm);

                    // Arched castle portcullis gateway in the center (|x| < 2.6, y < 4.2)!
                    float archDist = length(vec2(p.x, max(p.y - 2.1, 0.0)));
                    if (archDist < 2.2 && p.y < 4.3) {
                        float barX = smoothstep(0.08, 0.03, abs(fract(p.x * 1.25) - 0.5));
                        float barY = smoothstep(0.08, 0.03, abs(fract(p.y * 1.15) - 0.5));
                        vec3 gateBg = mix(vec3(0.05, 0.03, 0.08), vec3(0.95, 0.42, 0.12), uFire * 0.65 + 0.15);
                        wall = mix(gateBg, vec3(0.18, 0.18, 0.22), max(barX, barY) * 0.85);
                    }
                    // Royal crimson-and-gold castle banners flanking the fortress gate!
                    if (abs(abs(p.x) - 3.6) < 0.52 && p.y > 1.8 && p.y < 5.0) {
                        float sway = sin(uTime * 3.0 + p.y * 1.4) * 0.05;
                        float bx = abs(abs(p.x) - 3.6 + sway);
                        float swallowTail = 1.8 + bx * 0.75;
                        if (bx < 0.48 && p.y > swallowTail) {
                            float trim = smoothstep(0.36, 0.44, bx);
                            vec3 bannerCol = mix(vec3(0.68, 0.10, 0.16), vec3(0.95, 0.78, 0.22), trim);
                            wall = bannerCol * (0.75 + 0.35 * warm);
                        }
                    }
                    // Warm glowing gothic arched lancet tower windows with dark iron mullions!
                    if (inTower > 0.5) {
                        vec2 wp = vec2(abs(p.x) - 8.0, p.y - 7.35);
                        float archW = length(vec2(wp.x, max(wp.y - 0.55, 0.0)));
                        if (archW < 0.58 && wp.y > -0.85 && wp.y < 1.15) {
                            float mullion = max(smoothstep(0.06, 0.02, abs(wp.x)), smoothstep(0.06, 0.02, abs(wp.y - 0.15)));
                            vec3 glass = mix(vec3(1.0, 0.62, 0.18), vec3(1.0, 0.92, 0.55), clamp((wp.y + 0.85) * 0.5, 0.0, 1.0)) * (0.95 + 0.30 * flick);
                            wall = mix(glass, vec3(0.14, 0.12, 0.16), mullion * 0.9);
                        }
                    }
                    wall += torchGlow(p, tL) + torchGlow(p, tR);
                    col = mix(vec3(0.22, 0.14, 0.28), wall, fog);
                    maxT = tb;
                }
            }
        }
    }

    // 4. Floating glowing castle fire embers drifting upward in the twilight!
    for (int i = 0; i < 6; i++) {
        float fi = float(i);
        float ex = fract(0.14 + fi * 0.17 + sin(uTime * 0.45 + fi * 2.1) * 0.05);
        float ey = fract(uTime * (0.06 + fi * 0.012) + fi * 0.29);
        float ed = length((vUv - vec2(ex, ey)) * vec2(uAspect, 1.0));
        col += vec3(1.0, 0.68, 0.22) * exp(-ed * 65.0) * (0.65 + 0.45 * uFire);
    }

    // Ambient Azure Shield glow on left edge + Crimson Damage flash!
    float edge = smoothstep(0.45, 1.25, length(ndc));
    col += vec3(0.18, 0.78, 1.0) * edge * uShield * 0.32;
    col += vec3(1.0, 0.14, 0.16) * edge * uDamage * 0.60;

    float vig = 1.0 - 0.22 * dot(ndc * vec2(0.85, 0.9), ndc * vec2(0.85, 0.9));
    col = aces(col * vig * 1.12);
    fragColor = vec4(col, 1.0);
}
