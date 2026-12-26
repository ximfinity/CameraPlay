#version 300 es
precision highp float;
#include "noise.glsl"

// NEON BEAT SLASHER — AAA ray-traced 3D cyberpunk rhythm arena.
// Glossy wet-mirror highway deck with real reflected neon light arches, twin 3D audio-reactive
// skyscraper EQ pillars, sweeping volumetric ceiling lasers, glowing lane rails, and a pulsing
// synthwave horizon portal. Camera basis matches Camera3D.kt so 3D projected rhythm cubes,
// walls, and energy sabers align seamlessly with the track.

in vec2 vUv;
out vec4 fragColor;

uniform float uTime;
uniform vec3 uCamPos;
uniform vec3 uCamRight;
uniform vec3 uCamUp;
uniform vec3 uCamFwd;
uniform float uTanHalfFov;
uniform float uAspect;
uniform float uScroll;       // forward travel distance in meters
uniform float uBeat;         // 0..1 sharp beat pulse
uniform float uCombo;        // 0..1 fever intensity
uniform vec4 uBands;         // 4-band audio spectrum (bass, low-mid, high-mid, treble)
uniform vec2 uSlashFlash;    // x = left cyan flash, y = right magenta flash

const float PI = 3.14159265;
const float TRACK_HALF = 1.95;

float hash(vec2 p) { return hash12(p); }
float valueNoise(vec2 p) { return 0.5 + 0.5 * snoise(p); }
float fbm(vec2 p) { return clamp(0.5 + 0.5 * fbm2(p, 4), 0.0, 1.0); }

vec3 aces(vec3 x) {
    return clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
}

// Color of the glowing tunnel neon arches along z.
vec3 archColor(float xSide, float fever) {
    vec3 leftCol  = mix(vec3(0.08, 0.88, 1.0), vec3(0.25, 1.0, 0.85), fever * 0.5);
    vec3 rightCol = mix(vec3(1.0, 0.16, 0.72), vec3(1.0, 0.65, 0.22), fever * 0.5);
    return mix(leftCol, rightCol, smoothstep(-0.6, 0.6, xSide));
}

// Distant synthwave cosmos + swirling portal horizon + volumetric laser shafts.
vec3 backdrop(vec3 rd) {
    float h = clamp(rd.y, -0.2, 1.0);
    // Deep midnight violet-indigo void with faint nebula clouds.
    vec3 col = mix(vec3(0.05, 0.02, 0.14), vec3(0.015, 0.01, 0.06), smoothstep(0.0, 0.65, max(h, 0.0)));
    float neb = fbm(rd.xy * 3.8 + vec2(uTime * 0.04, -uTime * 0.02));
    col += vec3(0.14, 0.04, 0.28) * smoothstep(0.35, 0.85, neb) * smoothstep(-0.05, 0.35, rd.y);
    col += vec3(0.03, 0.16, 0.28) * smoothstep(0.45, 0.9, fbm(rd.xy * 5.2 - vec2(uTime * 0.03))) * smoothstep(0.0, 0.4, rd.y);

    // Horizon sunset-cyber glow band.
    float horiz = exp(-abs(rd.y - 0.03) * 14.0);
    col += mix(vec3(0.55, 0.10, 0.75), vec3(0.15, 0.75, 1.0), 0.5 + 0.5 * sin(uTime * 0.5)) * horiz * (0.45 + 0.35 * uBeat);

    // Center vanishing-point energy portal!
    vec2 portal = rd.xy - vec2(0.0, 0.06);
    float pr = length(portal);
    float pAng = atan(portal.y, portal.x);
    float ring1 = exp(-abs(pr - (0.095 + 0.012 * uBeat)) * 75.0);
    float ring2 = exp(-abs(pr - (0.165 - 0.01 * uBands.x)) * 55.0);
    float spokes = 0.5 + 0.5 * cos(pAng * 8.0 + uTime * 2.2);
    col += vec3(0.20, 0.92, 1.0) * ring1 * (1.1 + 0.8 * uBeat);
    col += vec3(1.0, 0.22, 0.78) * ring2 * (0.75 + 0.6 * spokes);
    col += vec3(0.45, 0.25, 0.95) * exp(-pr * 11.0) * (0.65 + 0.45 * uBeat);

    // Crisp circular twinkling stars in the upper vault.
    if (rd.y > 0.06) {
        vec2 sg = rd.xy * 95.0;
        vec2 sc = floor(sg);
        vec2 sf = fract(sg) - 0.5;
        float sh = hash(sc);
        if (sh > 0.965) {
            vec2 jitter = vec2(hash(sc + 7.1), hash(sc + 13.7)) * 0.5 - 0.25;
            float star = smoothstep(0.22, 0.03, length(sf - jitter));
            float tw = 0.55 + 0.45 * sin(uTime * 5.0 + sh * 40.0);
            col += vec3(0.85, 0.94, 1.0) * star * tw * smoothstep(0.06, 0.25, rd.y) * 1.1;
        }
    }

    // 4 sweeping volumetric concert lasers slicing across the upper arena.
    for (int i = 0; i < 4; i++) {
        float fi = float(i);
        float side = (mod(fi, 2.0) < 0.5) ? -1.0 : 1.0;
        vec2 origin = vec2(side * (0.36 + 0.14 * floor(fi * 0.5)), 0.48);
        float sweep = -side * (0.55 + 0.32 * sin(uTime * (0.9 + fi * 0.25) + fi * 1.7));
        vec2 dir = normalize(vec2(sin(sweep), -cos(sweep)));
        vec2 rel = rd.xy - origin;
        float proj = dot(rel, dir);
        if (proj > 0.0) {
            float perp = length(rel - dir * proj);
            float beam = exp(-perp * (42.0 - 10.0 * uBeat)) * exp(-proj * 1.15);
            vec3 lCol = (side < 0.0) ? vec3(0.12, 0.92, 1.0) : vec3(1.0, 0.18, 0.75);
            col += lCol * beam * (0.28 + 0.32 * uBeat + 0.22 * uCombo);
        }
    }
    return col;
}

// Evaluates repeating 3D tunnel light arches & twin EQ skyscraper walls along the view ray.
vec3 traceTunnel(vec3 ro, vec3 rd, float maxT) {
    vec3 glow = vec3(0.0);

    // 1. Twin outer audio-reactive skyscraper EQ walls at |x| = 4.6 m.
    if (abs(rd.x) > 0.001) {
        float side = sign(rd.x);
        float tx = (side * 4.6 - ro.x) / rd.x;
        if (tx > 0.2 && tx < maxT) {
            vec3 p = ro + rd * tx;
            if (p.y > -0.6 && p.y < 14.0) {
                float zW = p.z + uScroll;
                float colIdx = floor(zW / 2.2);
                float colU = fract(zW / 2.2);
                float bandIdx = mod(abs(colIdx), 4.0);
                float band = (bandIdx < 0.5) ? uBands.x : (bandIdx < 1.5 ? uBands.y : (bandIdx < 2.5 ? uBands.z : uBands.w));
                float pillarH = 1.4 + (0.45 + 0.55 * hash(vec2(colIdx, side))) * (3.6 + 4.8 * band);
                float pillarMask = smoothstep(0.10, 0.16, colU) * smoothstep(0.90, 0.84, colU);
                if (p.y > 0.0 && p.y < pillarH && pillarMask > 0.01) {
                    float seg = fract(p.y * 2.4);
                    float lit = smoothstep(0.18, 0.30, seg) * smoothstep(0.88, 0.75, seg);
                    float topHot = smoothstep(pillarH - 0.8, pillarH, p.y);
                    vec3 baseC = (side < 0.0) ? vec3(0.10, 0.85, 1.0) : vec3(1.0, 0.18, 0.72);
                    vec3 barC = mix(baseC, vec3(1.0, 0.92, 0.45), topHot * 0.75);
                    float fog = exp(-tx * 0.022);
                    glow += barC * lit * pillarMask * (0.35 + 0.65 * band + 0.3 * uBeat) * fog;
                }
            }
        }
    }

    // 2. Repeating 3D neon portal arches every 6.5 meters along +z!
    float spacing = 6.5;
    float baseZ = floor((ro.z + uScroll) / spacing) * spacing - uScroll;
    if (rd.z > 0.04) {
        for (int i = 1; i <= 14; i++) {
            float zPlane = baseZ + float(i) * spacing;
            float t = (zPlane - ro.z) / rd.z;
            if (t <= 0.15 || t >= maxT) continue;
            vec3 p = ro + rd * t;
            // Octagonal neon arch centered at (0, 2.05) with radius ~3.35 m.
            vec2 q = vec2(abs(p.x), p.y - 1.95);
            float oct = max(max(q.x * 0.86 + q.y * 0.50, q.x), q.y * 1.05);
            float dArch = abs(oct - 3.05);
            if (p.y > -0.05 && dArch < 0.55) {
                float pulse = 0.65 + 0.55 * uBeat + 0.35 * sin(float(i) * 0.9 - uTime * 5.0);
                float core = exp(-dArch * 28.0);
                float halo = exp(-dArch * 6.5) * 0.32;
                float fog = exp(-t * 0.024);
                vec3 aCol = archColor(p.x, uCombo);
                glow += (aCol * (core * 1.45 + halo) + vec3(1.0) * core * 0.45) * pulse * fog;
            }
        }
    }
    return glow;
}

void main() {
    vec2 ndc = vUv * 2.0 - 1.0;
    vec3 rd = normalize(uCamFwd + ndc.x * uAspect * uTanHalfFov * uCamRight + ndc.y * uTanHalfFov * uCamUp);

    vec3 col = backdrop(rd);
    float maxT = 135.0;

    // Intersect glossy 3D highway floor at y = 0.0.
    if (rd.y < -0.002) {
        float tf = -uCamPos.y / rd.y;
        if (tf > 0.1 && tf < maxT) {
            vec3 p = uCamPos + rd * tf;
            float zW = p.z + uScroll;
            float fog = exp(-tf * 0.020);
            float ax = abs(p.x);

            if (ax < TRACK_HALF + 0.22) {
                // Glossy obsidian carbon-mirror track surface with micro-roughness.
                float micro = valueNoise(vec2(p.x * 9.0, zW * 1.6)) * 0.06;
                vec3 surf = vec3(0.03, 0.025, 0.065) + vec3(micro * 0.5, micro * 0.4, micro);

                // Crisp moving perspective grid & 3-lane dividers.
                float zGrid = smoothstep(0.94, 0.99, abs(cos(zW * (PI / 3.25))));
                float laneSep = exp(-abs(ax - 0.65) * 34.0);
                float centerDash = exp(-ax * 48.0) * smoothstep(0.2, 0.6, sin(zW * 1.4));
                surf += vec3(0.18, 0.35, 0.72) * zGrid * (0.28 + 0.35 * uBeat);
                surf += vec3(0.22, 0.78, 1.0) * laneSep * 0.55;
                surf += vec3(0.75, 0.45, 1.0) * centerDash * 0.30;

                // Glowing dual neon side guardrails (cyan left, magenta right).
                float railDist = abs(ax - TRACK_HALF);
                float railCore = exp(-railDist * 26.0);
                float railHalo = exp(-railDist * 5.0) * 0.45;
                vec3 railCol = archColor(p.x, uCombo);
                surf += railCol * (railCore * 1.8 + railHalo) * (0.85 + 0.45 * uBeat);

                // Glowing 3D hit-zone gate stripe at z = 1.65 m (where the player slashes!).
                float gateDist = abs(p.z - 1.65);
                float gateLine = exp(-gateDist * 14.0);
                float gateChev = 0.55 + 0.45 * sin(ax * 12.0 - uTime * 8.0);
                surf += mix(vec3(0.25, 1.0, 0.85), vec3(1.0, 0.9, 0.35), uBeat) * gateLine * gateChev * 0.85;

                // Real mirror reflection of backdrop + neon arches + EQ walls!
                vec3 reflRd = reflect(rd, normalize(vec3((micro - 0.03) * 0.25, 1.0, 0.0)));
                vec3 refl = backdrop(reflRd) + traceTunnel(p + vec3(0.0, 0.02, 0.0), reflRd, 90.0) * 0.78;
                float fresnel = mix(0.28, 0.76, pow(1.0 - max(dot(-rd, vec3(0.0, 1.0, 0.0)), 0.0), 3.0));
                col = mix(col, surf + refl * fresnel, fog);
                maxT = tf;
            } else {
                // Dark abyssal lower floor reflecting distant neon mist.
                float gridA = smoothstep(0.96, 0.995, max(abs(sin(p.x * 1.2)), abs(sin(zW * 0.5))));
                vec3 abyss = vec3(0.015, 0.01, 0.04) + vec3(0.18, 0.08, 0.40) * gridA * 0.35;
                col = mix(col, abyss, fog * 0.85);
                maxT = tf;
            }
        }
    }

    // Overlay 3D tunnel light arches and outer skyscraper EQ towers.
    col += traceTunnel(uCamPos, rd, maxT);

    // Dynamic left/right edge saber slash bloom!
    float leftEdge = pow(clamp(1.0 - vUv.x * 2.2, 0.0, 1.0), 2.5);
    float rightEdge = pow(clamp(vUv.x * 2.2 - 1.2, 0.0, 1.0), 2.5);
    col += vec3(0.10, 0.90, 1.0) * leftEdge * uSlashFlash.x * 0.55;
    col += vec3(1.0, 0.18, 0.75) * rightEdge * uSlashFlash.y * 0.55;

    // Subtle cinematic vignette + ACES filmic tone map.
    float vig = 1.0 - 0.28 * dot(ndc * vec2(0.85, 0.9), ndc * vec2(0.85, 0.9));
    col = aces(col * vig * 1.15);
    fragColor = vec4(col, 1.0);
}
