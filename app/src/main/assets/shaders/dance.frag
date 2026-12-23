#version 300 es
precision highp float;
#include "noise.glsl"

// DANCE PARTY STAGE: vibrant neon concert floor with pulsing spotlight beams,
// rhythm equalizer bars, disco sparkles, and an illuminated dance floor.

in vec2 vUv;
out vec4 fragColor;
uniform float uTime;
uniform float uAspect;
uniform float uBeat;   // 1 on the beat, decays quickly toward 0
uniform float uEnergy; // 0..1 combo / groove energy

void main() {
    vec2 uv = vUv;
    vec2 p = vec2(uv.x * uAspect, uv.y);
    float cx = uAspect * 0.5;

    // Deep starry concert backdrop.
    vec3 skyTop = vec3(0.08, 0.05, 0.22);
    vec3 skyMid = vec3(0.24, 0.08, 0.38);
    vec3 col = mix(skyMid, skyTop, smoothstep(0.25, 1.0, uv.y));

    // Sweeping neon spotlight beams from the top truss.
    for (int i = 0; i < 4; i++) {
        float fi = float(i);
        float ox = uAspect * (0.14 + fi * 0.24);
        float sway = sin(uTime * (0.7 + fi * 0.19) + fi * 1.7) * 0.35;
        vec2 dir = normalize(vec2(sway, -1.0));
        vec2 rel = p - vec2(ox, 1.05);
        float along = max(dot(rel, dir), 0.0);
        float perp = abs(dot(rel, vec2(-dir.y, dir.x)));
        float cone = 0.03 + along * 0.19;
        float beam = exp(-pow(perp / cone, 2.0) * 2.4) * smoothstep(1.3, 0.0, along);
        vec3 tint = 0.55 + 0.45 * cos(6.2831 * (fi * 0.24 + uTime * 0.04 + vec3(0.0, 0.33, 0.67)));
        col += tint * beam * (0.22 + 0.18 * uBeat + 0.14 * uEnergy);
    }

    // Back-wall equalizer bars bouncing to the beat.
    float horizon = 0.28;
    if (uv.y > horizon && uv.y < 0.72) {
        float bars = 18.0;
        float bx = uv.x * bars;
        float bi = floor(bx);
        float bf = fract(bx);
        float barMask = smoothstep(0.08, 0.18, bf) * smoothstep(0.92, 0.82, bf);
        float wave = 0.5 + 0.5 * sin(uTime * 4.5 + bi * 1.1) * cos(uTime * 2.3 - bi * 0.7);
        float barH = 0.06 + (0.14 + 0.16 * uBeat + 0.10 * uEnergy) * wave;
        float h = uv.y - horizon;
        float inBar = step(h, barH) * barMask;
        float seg = smoothstep(0.08, 0.25, fract(h * 38.0));
        vec3 eqCol = mix(vec3(0.2, 0.9, 1.0), vec3(1.0, 0.35, 0.85), clamp(h / 0.32, 0.0, 1.0));
        col += eqCol * inBar * seg * 0.35;
    }

    // Illuminated checkered perspective dance floor.
    if (uv.y <= horizon) {
        float depth = (horizon - uv.y) / horizon; // 0 at horizon, 1 at bottom
        float z = 1.0 / (depth + 0.16);
        float fx = (p.x - cx) * z * 0.62;
        float fz = z * 0.85 - uTime * 0.4;
        vec2 tile = floor(vec2(fx, fz));
        vec2 tf = fract(vec2(fx, fz));
        float checker = mod(tile.x + tile.y, 2.0);
        float gridLine = smoothstep(0.04, 0.1, tf.x) * smoothstep(0.96, 0.9, tf.x) *
                         smoothstep(0.04, 0.1, tf.y) * smoothstep(0.96, 0.9, tf.y);
        float hue = hash12(tile) + floor(uTime * 1.5) * 0.11;
        vec3 tileCol = 0.5 + 0.5 * cos(6.2831 * (hue + vec3(0.0, 0.33, 0.67)));
        vec3 baseFloor = mix(vec3(0.11, 0.08, 0.24), tileCol * (0.45 + 0.35 * uBeat), checker * 0.65 + 0.25);
        baseFloor *= 0.65 + 0.35 * gridLine;
        // Fade smoothly toward the horizon.
        float fog = smoothstep(0.0, 0.35, depth);
        col = mix(vec3(0.28, 0.12, 0.45), baseFloor, fog);
        // Bright neon stage edge line.
        col += vec3(0.95, 0.45, 1.0) * exp(-depth * 45.0) * (0.7 + 0.5 * uBeat);
    }

    // Twinkling disco sparkles across the upper room.
    vec2 g = p * 34.0;
    vec2 cell = floor(g);
    vec2 h = hash22(cell);
    float spark = smoothstep(0.09, 0.0, length(fract(g) - h)) * step(0.84, hash12(cell + 13.0));
    float tw = 0.35 + 0.65 * sin(uTime * 4.5 + h.x * 28.0);
    col += vec3(1.0, 0.95, 1.0) * spark * tw * (0.45 + 0.45 * uBeat + 0.25 * uEnergy) * smoothstep(0.22, 0.5, uv.y);

    // Subtle edge vignette so characters and HUD pop.
    vec2 q = uv - 0.5;
    col *= 1.0 - dot(q, q) * 0.55;
    fragColor = vec4(col, 1.0);
}
