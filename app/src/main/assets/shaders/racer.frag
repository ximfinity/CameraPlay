#version 300 es
precision highp float;
#include "noise.glsl"

// TURBO KART RACER — AAA 3D pseudo-ray-traced OutRun / Mario Kart style perspective highway.
// Supports 3 rich scenic circuits (0 = Sunset Coast, 1 = Canyon Rush, 2 = Neon Tokyo) with
// dynamic road curvature, striped racing curbs, sunlit ocean/mesa/skyline horizons, volumetric
// sunset clouds, wet specular reflections, and nitro boost radial speed lines!

in vec2 vUv;
out vec4 fragColor;

uniform float uTime;
uniform float uAspect;
uniform float uScroll;    // forward distance traveled (meters)
uniform float uPlayerX;   // -1.2 .. +1.2 player lateral offset on road
uniform float uCurve;     // live road curvature (-1.0 .. +1.0)
uniform float uBoost;     // 0..1 nitro turbo active
uniform float uTheme;     // 0 = Sunset Coast, 1 = Canyon Rush, 2 = Neon Tokyo

const float PI = 3.14159265;
const float HORIZON_Y = 0.56;

float hash(vec2 p) { return hash12(p); }
float valueNoise(vec2 p) { return 0.5 + 0.5 * snoise(p); }
float fbm(vec2 p) { return clamp(0.5 + 0.5 * fbm2(p, 4), 0.0, 1.0); }

vec3 aces(vec3 x) {
    return clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
}

// Layered sky, sun/moon, volumetric clouds, and distant coastal/canyon/city skyline!
vec3 drawSky(vec2 uv) {
    float h = clamp((uv.y - HORIZON_Y) / (1.0 - HORIZON_Y), 0.0, 1.0);
    float sx = (uv.x - 0.5) * uAspect;
    float panX = sx - uCurve * 0.28;

    vec3 col;
    if (uTheme < 0.5) {
        // 0: Sunset Coast — golden apricot horizon rising to tropical cerulean zenith.
        vec3 bot = vec3(1.00, 0.58, 0.28);
        vec3 mid = vec3(0.95, 0.42, 0.52);
        vec3 top = vec3(0.16, 0.36, 0.78);
        col = mix(bot, mid, smoothstep(0.0, 0.36, h));
        col = mix(col, top, smoothstep(0.28, 0.95, h));

        // Glowing setting sun + warm solar halo!
        vec2 sunPos = vec2(0.12 - uCurve * 0.22, HORIZON_Y + 0.14);
        float sd = length(vec2(sx, uv.y) - sunPos);
        col += vec3(1.0, 0.92, 0.55) * exp(-sd * 7.5) * 0.75;
        col += vec3(1.0, 0.98, 0.85) * smoothstep(0.068, 0.056, sd) * 1.2;

        // Volumetric sunlit clouds.
        float c = fbm(vec2(panX * 2.4 + uTime * 0.03, h * 5.2));
        float cloudMask = smoothstep(0.46, 0.78, c) * smoothstep(0.02, 0.22, h) * smoothstep(0.95, 0.45, h);
        vec3 cloudCol = mix(vec3(1.0, 0.78, 0.52), vec3(1.0, 0.94, 0.86), smoothstep(0.1, 0.6, h));
        col = mix(col, cloudCol, cloudMask * 0.65);

        // Distant volcanic island silhouette & turquoise bay strip along horizon.
        float islandH = 0.055 * exp(-pow((panX - 0.42) * 2.6, 2.0)) + 0.032 * exp(-pow((panX + 0.55) * 3.0, 2.0));
        islandH += 0.015 * fbm(vec2(panX * 8.0, 1.0));
        if (uv.y - HORIZON_Y < islandH) {
            col = mix(vec3(0.20, 0.22, 0.40), vec3(0.45, 0.32, 0.46), clamp((uv.y - HORIZON_Y) / max(islandH, 0.001), 0.0, 1.0));
        }
    } else if (uTheme < 1.5) {
        // 1: Canyon Rush — dramatic golden-red desert sky with flat-topped Monument Valley mesas.
        vec3 bot = vec3(1.00, 0.72, 0.34);
        vec3 mid = vec3(0.92, 0.38, 0.24);
        vec3 top = vec3(0.24, 0.20, 0.52);
        col = mix(bot, mid, smoothstep(0.0, 0.42, h));
        col = mix(col, top, smoothstep(0.32, 0.96, h));

        vec2 sunPos = vec2(-0.22 - uCurve * 0.22, HORIZON_Y + 0.17);
        float sd = length(vec2(sx, uv.y) - sunPos);
        col += vec3(1.0, 0.85, 0.42) * exp(-sd * 6.5) * 0.85;
        col += vec3(1.0, 0.97, 0.82) * smoothstep(0.062, 0.052, sd) * 1.15;

        // Stepped desert mesas!
        float m1 = smoothstep(0.35, 0.30, abs(panX + 0.52)) * 0.095;
        float m2 = smoothstep(0.24, 0.20, abs(panX - 0.38)) * 0.078;
        float m3 = smoothstep(0.18, 0.14, abs(panX - 0.02)) * 0.048;
        float mesaH = max(max(m1, m2), m3) + 0.012 * fbm(vec2(panX * 9.0, 2.0));
        if (uv.y - HORIZON_Y < mesaH) {
            float fy = (uv.y - HORIZON_Y) / max(mesaH, 0.001);
            col = mix(vec3(0.46, 0.19, 0.14), vec3(0.76, 0.36, 0.22), fy);
        }
    } else {
        // 2: Neon Tokyo — cyberpunk indigo twilight, twin neon moon, & glowing skyscraper skyline!
        vec3 bot = vec3(0.28, 0.08, 0.48);
        vec3 mid = vec3(0.08, 0.05, 0.24);
        vec3 top = vec3(0.02, 0.02, 0.09);
        col = mix(bot, mid, smoothstep(0.0, 0.40, h));
        col = mix(col, top, smoothstep(0.35, 0.95, h));

        // Crisp circular twinkling stars.
        vec2 sg = vec2(panX * 48.0, h * 34.0);
        vec2 sc = floor(sg);
        vec2 sf = fract(sg) - 0.5;
        float sh = hash(sc);
        if (sh > 0.955) {
            vec2 jit = vec2(hash(sc + 3.1), hash(sc + 9.7)) * 0.48 - 0.24;
            float star = smoothstep(0.22, 0.03, length(sf - jit));
            float tw = 0.6 + 0.4 * sin(uTime * 4.5 + sh * 37.0);
            col += vec3(0.86, 0.94, 1.0) * star * tw * smoothstep(0.12, 0.48, h) * 1.15;
        }

        // Glowing synthwave moon with horizontal scan bands.
        vec2 moonPos = vec2(0.0 - uCurve * 0.25, HORIZON_Y + 0.18);
        float md = length(vec2(sx, uv.y) - moonPos);
        if (md < 0.085) {
            float band = smoothstep(0.15, 0.35, fract((uv.y - HORIZON_Y) * 48.0));
            vec3 mCol = mix(vec3(1.0, 0.18, 0.72), vec3(1.0, 0.88, 0.32), clamp((uv.y - moonPos.y + 0.085) / 0.17, 0.0, 1.0));
            col = mix(col, mCol * (0.7 + 0.3 * band), smoothstep(0.085, 0.080, md));
        }
        col += vec3(0.85, 0.18, 0.75) * exp(-md * 7.0) * 0.45;

        // Animated glowing skyscraper skyline!
        float bIdx = floor(panX * 14.0);
        float bU = fract(panX * 14.0);
        float bh = 0.035 + 0.11 * hash(vec2(bIdx, 7.0));
        if (uv.y - HORIZON_Y < bh && bU > 0.08 && bU < 0.92) {
            float winX = step(0.35, fract(bU * 4.0));
            float winY = step(0.45, fract((uv.y - HORIZON_Y) * 75.0));
            float winOn = step(0.45, hash(vec2(bIdx, floor((uv.y - HORIZON_Y) * 75.0))));
            vec3 neonW = (mod(bIdx, 2.0) < 0.5) ? vec3(0.15, 0.92, 1.0) : vec3(1.0, 0.22, 0.78);
            col = vec3(0.05, 0.04, 0.12) + neonW * winX * winY * winOn * 0.65;
        }
    }
    return col;
}

void main() {
    vec2 uv = vUv;
    vec3 col;

    if (uv.y >= HORIZON_Y) {
        col = drawSky(uv);
    } else {
        // Ground perspective projection!
        // Depth z grows smoothly as uv.y approaches HORIZON_Y.
        float p = max(HORIZON_Y - uv.y, 0.0025);
        float z = 0.62 / p;          // ~1.1 m near bottom, ~250 m at horizon
        float zWorld = z + uScroll;
        float fog = exp(-z * 0.0125);

        // Curving road centerline in screen-space x (matches TurboKartGame.kt projection!).
        float depthNorm = clamp(1.0 - p / HORIZON_Y, 0.0, 1.0);
        float curveShift = uCurve * depthNorm * depthNorm * 0.42;
        float roadCenter = 0.5 + curveShift - uPlayerX * (1.0 - depthNorm) * 0.34;
        float roadHalf = mix(0.48, 0.022, depthNorm);

        float dx = uv.x - roadCenter;
        float adx = abs(dx);
        float roadU = dx / max(roadHalf, 0.001); // -1..+1 across asphalt
        float seg = step(0.0, sin(zWorld * 0.78)); // alternating distance stripes

        if (abs(roadU) <= 1.0) {
            // --- ASPHALT HIGHWAY ---
            float grain = valueNoise(vec2(roadU * 14.0, zWorld * 1.4)) * 0.07;
            vec3 asphBase = (uTheme > 1.5)
                ? vec3(0.06, 0.06, 0.12)
                : vec3(0.17, 0.17, 0.21);
            vec3 road = asphBase + vec3(grain) + vec3(0.025) * seg;

            // Crisp glowing lane markings (3 lanes: dashes at +-0.33 and solid white/neon edges).
            float dash = smoothstep(0.0, 0.2, sin(zWorld * 1.55));
            float lane1 = smoothstep(0.032, 0.012, abs(abs(roadU) - 0.335)) * dash;
            float edgeLine = smoothstep(0.045, 0.015, abs(abs(roadU) - 0.94));
            vec3 lineCol = (uTheme > 1.5) ? vec3(0.20, 0.95, 1.0) : vec3(0.98, 0.96, 0.88);
            road = mix(road, lineCol, clamp(lane1 * 0.85 + edgeLine * 0.95, 0.0, 1.0));

            // Specular sunset / neon reflection down the center of the wet highway!
            float specStrip = exp(-roadU * roadU * 6.5) * (0.20 + 0.15 * uBoost);
            vec3 specCol = (uTheme < 0.5) ? vec3(1.0, 0.65, 0.35)
                         : (uTheme < 1.5) ? vec3(1.0, 0.55, 0.25)
                         : vec3(0.95, 0.25, 0.85);
            road += specCol * specStrip * smoothstep(0.0, 0.85, depthNorm);
            col = road;
        } else if (abs(roadU) <= 1.13) {
            // --- RED & WHITE (OR NEON) RACING RUMBLE CURBS ---
            vec3 curbA = (uTheme > 1.5) ? vec3(0.10, 0.92, 1.0) : vec3(0.95, 0.18, 0.18);
            vec3 curbB = (uTheme > 1.5) ? vec3(1.0, 0.18, 0.76) : vec3(0.97, 0.97, 0.99);
            col = mix(curbA, curbB, seg);
        } else {
            // --- SCENIC SIDE TERRAIN ---
            if (uTheme < 0.5) {
                // Sunset Coast: sparkling turquoise ocean on the left, warm golden beach + lush palm grass on the right!
                if (roadU < 0.0) {
                    float wave = sin(zWorld * 1.1 + uv.x * 16.0 + uTime * 3.0) * 0.5 + 0.5;
                    vec3 sea = mix(vec3(0.05, 0.42, 0.68), vec3(0.14, 0.72, 0.85), wave * 0.6 + depthNorm * 0.4);
                    // Shimmering sun reflection across the water!
                    float sunSpec = pow(max(0.0, 1.0 - abs(uv.x - 0.28) * 3.5), 3.0) * (0.4 + 0.6 * wave);
                    sea += vec3(1.0, 0.78, 0.42) * sunSpec * 0.75;
                    // White foaming shoreline next to the highway!
                    float foam = exp(-(abs(roadU) - 1.13) * 5.0) * (0.5 + 0.5 * sin(zWorld * 2.2 + uTime * 4.0));
                    col = mix(sea, vec3(0.92, 0.96, 1.0), foam * 0.65);
                } else {
                    vec3 grassA = vec3(0.24, 0.62, 0.26);
                    vec3 grassB = vec3(0.19, 0.52, 0.22);
                    vec3 sand = vec3(0.92, 0.76, 0.48);
                    float sandy = exp(-(abs(roadU) - 1.13) * 2.2);
                    col = mix(mix(grassA, grassB, seg), sand, sandy * 0.75);
                }
            } else if (uTheme < 1.5) {
                // Canyon Rush: red-rock desert floor with alternating sunlit strata bands!
                vec3 rockA = vec3(0.76, 0.36, 0.20);
                vec3 rockB = vec3(0.64, 0.28, 0.16);
                col = mix(rockA, rockB, seg);
            } else {
                // Neon Tokyo: dark glossy cyberpunk grid deck!
                float gx = smoothstep(0.90, 0.98, abs(sin(roadU * 3.2)));
                float gz = smoothstep(0.90, 0.98, abs(sin(zWorld * 0.65)));
                col = vec3(0.03, 0.02, 0.08) + vec3(0.85, 0.18, 0.78) * max(gx, gz) * 0.45;
            }
        }

        // Blend seamlessly into the horizon atmosphere!
        vec3 horizonFog = (uTheme < 0.5) ? vec3(1.0, 0.62, 0.38)
                        : (uTheme < 1.5) ? vec3(0.98, 0.66, 0.36)
                        : vec3(0.28, 0.08, 0.48);
        col = mix(horizonFog, col, fog);
    }

    // Radial Nitro Boost speed-lines around screen edges!
    if (uBoost > 0.02) {
        vec2 c = (uv - vec2(0.5, 0.46)) * vec2(uAspect, 1.0);
        float r = length(c);
        float ang = atan(c.y, c.x);
        float streak = pow(max(0.0, sin(ang * 28.0 + uTime * 22.0) * sin(ang * 13.0 - uTime * 15.0)), 4.0);
        float edge = smoothstep(0.32, 0.92, r);
        col += mix(vec3(0.25, 0.95, 1.0), vec3(1.0, 0.82, 0.25), 0.35) * streak * edge * uBoost * 0.85;
    }

    // Subtle cinematic vignette & ACES filmic tone map.
    vec2 ndc = uv * 2.0 - 1.0;
    float vig = 1.0 - 0.18 * dot(ndc * vec2(0.85, 0.9), ndc * vec2(0.85, 0.9));
    col = aces(col * vig * 1.12);
    fragColor = vec4(col, 1.0);
}
