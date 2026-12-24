#version 300 es
precision highp float;
#include "noise.glsl"

// DANCE PARTY ARENA: vibrant neon pop concert stage with hanging mirror disco balls,
// volumetric spotlights & neon lasers, thumping twin speaker stacks, 4-band reactive
// LED equalizer wall, cheering glowstick crowd, and glossy reflective LED dance floor.

in vec2 vUv;
out vec4 fragColor;
uniform float uTime;
uniform float uAspect;
uniform float uBeat;   // 1 on the beat, decays quickly toward 0
uniform float uEnergy; // 0..1 combo / groove energy
uniform vec4  uBands;  // x=bass, y=midLow, z=midHigh, w=treble (0..1)
uniform float uTempo;  // normalized tempo speed (bpm / 110.0)

const float PI  = 3.14159265;
const float TAU = 6.28318530;

/** Evaluates a smooth reactive frequency curve across [0..1] from the 4 audio bands. */
float bandAt(float u, float tempo) {
    // Symmetric concert EQ layout: punchy bass on edges + center-low, mids & treble dancing smoothly.
    float d = abs(u - 0.5) * 2.0; // 0 at center, 1 at edges
    float bBass = uBands.x;
    float bMidL = uBands.y;
    float bMidH = uBands.z;
    float bTreb = uBands.w;
    float base;
    if (d < 0.33) base = mix(bBass, bMidL, d / 0.33);
    else if (d < 0.67) base = mix(bMidL, bMidH, (d - 0.33) / 0.34);
    else base = mix(bMidH, bTreb, (d - 0.67) / 0.33);
    float ripple = 0.72 + 0.28 * sin(uTime * 4.5 * tempo + u * 26.0) * cos(uTime * 2.7 * tempo - u * 17.0);
    return clamp(base * ripple + uBeat * 0.18 * (1.0 - d * 0.4), 0.0, 1.0);
}

/** Draws a hanging sparkling mirror disco ball at [center] with radius [rad]. */
vec3 addDiscoBall(vec3 col, vec2 p, vec2 center, float rad, float tempo) {
    // Hanging silver chain above the ball.
    if (p.y > center.y + rad * 0.85 && abs(p.x - center.x) < 0.0038) {
        float links = 0.7 + 0.3 * sin(p.y * 220.0);
        col = mix(col, vec3(0.75, 0.82, 0.95) * links, 0.85);
    }
    vec2 q = (p - center) / rad;
    float r2 = dot(q, q);
    // Soft luminous halo behind the disco ball.
    float halo = exp(-r2 * 1.45) * (0.28 + 0.24 * uBeat + 0.14 * uEnergy);
    col += mix(vec3(0.65, 0.45, 1.0), vec3(0.45, 0.92, 1.0), 0.5 + 0.5 * sin(uTime * 1.4)) * halo;

    if (r2 < 1.0) {
        float nz = sqrt(max(1.0 - r2, 0.0));
        vec3 n = vec3(q, nz);
        float lon = atan(q.x, nz) + uTime * 0.75 * tempo;
        float lat = asin(clamp(q.y, -1.0, 1.0));
        vec2 tile = vec2(lon * 6.5, lat * 6.5);
        vec2 tid = floor(tile);
        vec2 tf = fract(tile);
        float grout = smoothstep(0.05, 0.14, tf.x) * smoothstep(0.95, 0.86, tf.x)
                    * smoothstep(0.05, 0.14, tf.y) * smoothstep(0.95, 0.86, tf.y);
        float h = hash12(tid);
        vec3 facetTint = 0.65 + 0.35 * cos(TAU * (h + uTime * 0.15 + vec3(0.0, 0.33, 0.67)));
        float glint = pow(max(0.0, sin(lon * 2.0 + h * 18.0) * cos(lat * 2.0 + h * 12.0)), 6.0);
        float rim = pow(1.0 - nz, 2.2);
        vec3 ballCol = mix(vec3(0.18, 0.22, 0.34), facetTint * (0.65 + 0.65 * nz), grout);
        ballCol += vec3(1.0, 0.98, 1.0) * (glint * (1.1 + 0.7 * uBeat) + rim * 0.35);
        float edgeAA = 1.0 - smoothstep(0.92, 1.0, sqrt(r2));
        col = mix(col, ballCol, edgeAA);
    }
    return col;
}

/** Draws a twin concert speaker tower with thumping neon bass woofers. */
vec3 addSpeakerTower(vec3 col, vec2 uv, float side, float bassKick) {
    // side = -1 (left edge) or +1 (right edge)
    float xDist = side < 0.0 ? uv.x : (1.0 - uv.x);
    float w = 0.092;
    if (xDist > w || uv.y < 0.26 || uv.y > 0.76) return col;

    vec2 local = vec2(xDist / w, (uv.y - 0.26) / 0.50); // [0..1] across speaker face
    // Dark metallic enclosure with subtle brushed edge bevel.
    float bevel = smoothstep(0.0, 0.10, local.x) * smoothstep(1.0, 0.88, local.x)
                * smoothstep(0.0, 0.04, local.y) * smoothstep(1.0, 0.96, local.y);
    vec3 cab = mix(vec3(0.05, 0.06, 0.12), vec3(0.11, 0.13, 0.22), bevel);
    // Horizontal cabinet split seam between upper & lower speaker boxes.
    float split = smoothstep(0.012, 0.0, abs(local.y - 0.5));
    cab *= 1.0 - split * 0.55;

    // Two circular subwoofer cones that physically expand outward on bass hits!
    for (int i = 0; i < 2; i++) {
        float wy = i == 0 ? 0.26 : 0.74;
        vec2 wc = vec2(0.50, wy);
        vec2 d = (local - wc) * vec2(1.0, 2.05); // aspect-corrected circle inside tall box
        float r = length(d);
        float pump = 1.0 + bassKick * 0.14;
        float rOuter = 0.35 * pump;
        if (r < rOuter * 1.15) {
            float cone = smoothstep(rOuter, rOuter * 0.18, r);
            float cap  = 1.0 - smoothstep(rOuter * 0.24, rOuter * 0.30, r);
            float ring = exp(-pow((r - rOuter * 0.94) * 18.0, 2.0));
            vec3 woofer = mix(vec3(0.04, 0.05, 0.09), vec3(0.16, 0.18, 0.26), cone * 0.7);
            woofer = mix(woofer, vec3(0.24, 0.26, 0.36), cap);
            vec3 neonRing = i == 0 ? vec3(0.15, 0.92, 1.0) : vec3(1.0, 0.28, 0.82);
            woofer += neonRing * ring * (0.7 + 0.9 * bassKick);
            cab = mix(cab, woofer, smoothstep(rOuter * 1.12, rOuter * 0.96, r));
        }
    }
    // Neon cabinet edge strip facing center stage.
    float strip = exp(-pow((1.0 - local.x) * 14.0, 2.0));
    cab += mix(vec3(0.2, 0.85, 1.0), vec3(1.0, 0.35, 0.85), local.y) * strip * (0.45 + 0.45 * bassKick);
    return cab;
}

void main() {
    vec2 uv = vUv;
    vec2 p = vec2(uv.x * uAspect, uv.y);
    float cx = uAspect * 0.5;
    float tempo = clamp(uTempo, 0.65, 1.65);
    float bassKick = clamp(max(uBands.x, uBeat * 0.9), 0.0, 1.0);
    float horizon = 0.27;

    // 1. Deep starry concert arena dome with bass-reactive horizon glow.
    vec3 skyTop = vec3(0.04, 0.03, 0.14);
    vec3 skyMid = vec3(0.16, 0.05, 0.30);
    vec3 skyLow = vec3(0.32, 0.08, 0.44) * (0.85 + 0.32 * bassKick);
    vec3 col = mix(skyMid, skyTop, smoothstep(0.45, 1.0, uv.y));
    col = mix(skyLow, col, smoothstep(horizon, 0.58, uv.y));

    // Soft radial arena center aura behind the stage.
    float centerAura = exp(-length((p - vec2(cx, 0.50)) * vec2(0.85, 1.3)) * 2.2);
    col += mix(vec3(0.35, 0.10, 0.55), vec3(0.12, 0.42, 0.68), 0.5 + 0.5 * sin(uTime * 0.6))
         * centerAura * (0.32 + 0.22 * bassKick + 0.18 * uEnergy);

    // 2. Architectural overhead concert lighting truss & moving-head lamps.
    if (uv.y > 0.955) {
        float strut = 0.72 + 0.28 * abs(sin(p.x * 38.0));
        col = mix(col, vec3(0.10, 0.12, 0.20) * strut, smoothstep(0.955, 0.968, uv.y));
    }

    // 3. Six sweeping volumetric concert spotlights + crisp neon laser beams!
    for (int i = 0; i < 6; i++) {
        float fi = float(i);
        float ox = uAspect * (0.09 + fi * 0.164);
        float sway = sin(uTime * (0.65 + fi * 0.14) * tempo + fi * 1.45) * 0.42;
        vec2 dir = normalize(vec2(sway, -1.0));
        vec2 rel = p - vec2(ox, 0.99);
        float along = max(dot(rel, dir), 0.0);
        float perp = abs(dot(rel, vec2(-dir.y, dir.x)));
        vec3 tint = 0.55 + 0.45 * cos(TAU * (fi * 0.18 + uTime * 0.035 + vec3(0.0, 0.33, 0.67)));

        // Soft volumetric spotlight cone.
        float cone = 0.025 + along * 0.17;
        float beam = exp(-pow(perp / cone, 2.0) * 2.6) * smoothstep(1.25, 0.0, along);
        col += tint * beam * (0.17 + 0.16 * uBeat + 0.14 * uEnergy);

        // Crisp thin neon laser core pulsing with high-mid/treble & streak energy!
        float laserWidth = 0.0045 + 0.004 * along;
        float laser = exp(-pow(perp / laserWidth, 2.0)) * smoothstep(1.15, 0.0, along);
        col += (tint * 0.7 + vec3(0.35)) * laser * (0.14 + 0.24 * uBands.z + 0.28 * uEnergy);

        // Glowing lamp lens mounted on the truss.
        float lamp = exp(-length(p - vec2(ox, 0.965)) * 42.0);
        col += (tint + 0.5) * lamp * (0.75 + 0.45 * uBeat);
    }

    // 4. Rotating mirror-ball polka-dot light spots across the upper concert backdrop!
    if (uv.y > horizon) {
        vec2 dp = vec2(p.x + uTime * 0.08 * tempo, p.y - sin(p.x * 1.5 + uTime * 0.4) * 0.04) * 14.0;
        vec2 dc = floor(dp);
        vec2 dh = hash22(dc);
        float dotSpot = smoothstep(0.16, 0.03, length(fract(dp) - (0.2 + 0.6 * dh))) * step(0.76, hash12(dc + 5.0));
        float sparkle = 0.45 + 0.55 * sin(uTime * 5.0 * tempo + dh.x * 24.0);
        vec3 dotCol = 0.6 + 0.4 * cos(TAU * (dh.y + vec3(0.0, 0.33, 0.67)));
        col += dotCol * dotSpot * sparkle * (0.28 + 0.32 * uBeat + 0.18 * uEnergy) * smoothstep(horizon, 0.48, uv.y);
    }

    // 5. 24-Band High-Res Reactive LED Concert Equalizer Wall (between the speaker stacks).
    if (uv.y > horizon && uv.y < 0.74 && uv.x > 0.10 && uv.x < 0.90) {
        float eqU = (uv.x - 0.10) / 0.80;
        float bars = 24.0;
        float bx = eqU * bars;
        float bi = floor(bx);
        float bf = fract(bx);
        float barMask = smoothstep(0.08, 0.18, bf) * smoothstep(0.92, 0.82, bf);
        float level = bandAt((bi + 0.5) / bars, tempo);
        float barH = 0.05 + (0.26 + 0.11 * uEnergy) * level;
        float h = uv.y - horizon;
        float segIdx = floor(h * 46.0);
        float segF = fract(h * 46.0);
        float segMask = smoothstep(0.10, 0.28, segF) * smoothstep(0.96, 0.84, segF);
        float inBar = step(h, barH) * barMask;
        // Neon gradient: electric cyan -> vibrant violet -> hot magenta -> golden top.
        float ny = clamp(h / 0.36, 0.0, 1.0);
        vec3 eqCol = ny < 0.5
            ? mix(vec3(0.12, 0.92, 1.0), vec3(0.68, 0.32, 1.0), ny * 2.0)
            : mix(vec3(0.68, 0.32, 1.0), vec3(1.0, 0.82, 0.25), (ny - 0.5) * 2.0);
        col += eqCol * inBar * segMask * (0.42 + 0.25 * uBeat);
        // Bright white peak-hold LED cap floating just above each bar.
        float peakH = barH + 0.015;
        float cap = step(abs(h - peakH), 0.008) * barMask;
        col += vec3(1.0, 0.96, 1.0) * cap * (0.55 + 0.35 * uBeat);
    }

    // 6. Silhouetted cheering concert crowd bobbing along the back stage rim with neon glowsticks!
    if (uv.y >= horizon && uv.y < horizon + 0.085 && uv.x > 0.10 && uv.x < 0.90) {
        float crowdX = uv.x * 34.0;
        float cid = floor(crowdX);
        float cf = fract(crowdX);
        float bob = 0.014 * abs(sin(uTime * 5.2 * tempo + cid * 1.9)) + 0.016 * uBeat * hash12(vec2(cid, 9.0));
        float cy = (uv.y - horizon) - bob;
        float head = 1.0 - smoothstep(0.016, 0.022, length(vec2((cf - 0.5) * 0.055, cy - 0.036)));
        float body = step(cy, 0.034) * smoothstep(0.08, 0.22, cf) * smoothstep(0.92, 0.78, cf);
        float sil = max(head, body);
        col = mix(col, vec3(0.05, 0.03, 0.12), sil * 0.75);
        // Waving colorful neon glowstick on every other fan!
        if (hash12(vec2(cid, 3.0)) > 0.42) {
            float sway = sin(uTime * 6.5 * tempo + cid * 2.7) * 0.012;
            vec2 gBase = vec2(0.74, 0.038 + bob);
            vec2 gTop  = vec2(0.74 + sway * 14.0, 0.068 + bob);
            float gd = sdSegment(vec2(cf, uv.y - horizon), gBase, gTop);
            vec3 gCol = 0.55 + 0.45 * cos(TAU * (hash12(vec2(cid, 11.0)) + vec3(0.0, 0.33, 0.67)));
            col += gCol * exp(-gd * 22.0) * (0.7 + 0.5 * uBeat);
        }
    }

    // 7. Twin Hanging Mirror Disco Balls flanking the upper stage cleanly!
    col = addDiscoBall(col, p, vec2(cx - 0.46, 0.885), 0.064, tempo);
    col = addDiscoBall(col, p, vec2(cx + 0.46, 0.885), 0.064, tempo);

    // 8. Twin Concert Speaker Stacks on the far left and right edges!
    col = addSpeakerTower(col, uv, -1.0, bassKick);
    col = addSpeakerTower(col, uv,  1.0, bassKick);

    // 9. Glossy Reflective Perspective LED Dance Floor!
    if (uv.y <= horizon) {
        float depth = (horizon - uv.y) / horizon; // 0 at horizon, 1 at bottom
        float z = 1.0 / (depth + 0.15);
        float fx = (p.x - cx) * z * 0.64;
        float fz = z * 0.85 - uTime * 0.48 * tempo;
        vec2 tile = floor(vec2(fx, fz));
        vec2 tf = fract(vec2(fx, fz));
        float checker = mod(tile.x + tile.y, 2.0);
        float gridLine = smoothstep(0.04, 0.10, tf.x) * smoothstep(0.96, 0.90, tf.x)
                       * smoothstep(0.04, 0.10, tf.y) * smoothstep(0.96, 0.90, tf.y);
        float hue = hash12(tile) + floor(uTime * 1.4 * tempo) * 0.11;
        vec3 tileCol = 0.52 + 0.48 * cos(TAU * (hue + vec3(0.0, 0.33, 0.67)));
        vec3 baseFloor = mix(vec3(0.07, 0.05, 0.18), tileCol * (0.42 + 0.38 * bassKick), checker * 0.65 + 0.22);
        baseFloor *= 0.62 + 0.38 * gridLine;

        // Soft glossy mirror reflection of the back-wall EQ glow on the shiny stage floor!
        if (uv.x > 0.10 && uv.x < 0.90) {
            float eqRef = bandAt((uv.x - 0.10) / 0.80, tempo);
            float refMask = exp(-depth * 3.8) * eqRef;
            vec3 refCol = mix(vec3(0.18, 0.85, 1.0), vec3(1.0, 0.35, 0.85), depth);
            baseFloor += refCol * refMask * 0.35;
        }

        // Expanding radial neon beat shockwave ripple across the dance floor!
        float radial = length(vec2((p.x - cx) * 0.85, depth * 1.6));
        float ripple = exp(-pow((radial - (1.0 - uBeat) * 1.3) * 9.0, 2.0)) * uBeat;
        baseFloor += vec3(0.45, 0.95, 1.0) * ripple * 0.38;

        // Smooth stage haze near horizon + glowing neon horizon edge strip.
        float fog = smoothstep(0.0, 0.32, depth);
        col = mix(vec3(0.24, 0.10, 0.42), baseFloor, fog);
        col += vec3(0.95, 0.48, 1.0) * exp(-depth * 42.0) * (0.75 + 0.55 * bassKick);
    }

    // 10. Floating soft bokeh orbs drifting upward through the concert hall!
    for (int i = 0; i < 6; i++) {
        float fi = float(i);
        vec2 bPos = vec2(
            uAspect * fract(0.13 + fi * 0.173 + sin(uTime * 0.2 + fi) * 0.04),
            fract(0.32 + fi * 0.19 + uTime * (0.04 + 0.015 * fi))
        );
        float bd = length(p - bPos);
        float orb = smoothstep(0.055, 0.012, bd) * smoothstep(horizon, 0.45, bPos.y);
        vec3 bCol = 0.55 + 0.45 * cos(TAU * (fi * 0.21 + vec3(0.0, 0.33, 0.67)));
        col += bCol * orb * (0.14 + 0.12 * uEnergy + 0.10 * uBeat);
    }

    // Subtle edge vignette so Coach, Player, and DJ gauges pop crisply.
    vec2 q = uv - 0.5;
    col *= 1.0 - dot(q, q) * 0.48;
    fragColor = vec4(col, 1.0);
}
