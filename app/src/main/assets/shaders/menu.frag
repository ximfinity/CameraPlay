#version 300 es
precision highp float;
#include "noise.glsl"

// HOME SCREEN BACKDROP: a deep evening-blue gradient with slow drifting light blobs, twinkling
// specks and a soft glowing floor, so the game tiles stand out.

in vec2 vUv;
out vec4 fragColor;
uniform float uTime;
uniform float uAspect;

void main() {
    vec2 p = vec2(vUv.x * uAspect, vUv.y);
    vec3 top = vec3(0.10, 0.12, 0.32);
    vec3 bottom = vec3(0.30, 0.10, 0.38);
    vec3 col = mix(bottom, top, smoothstep(0.0, 1.0, vUv.y));

    // Drifting colored light blobs.
    for (int i = 0; i < 6; i++) {
        float fi = float(i);
        vec2 c = vec2(uAspect * (0.15 + 0.7 * fract(fi * 0.37 + 0.05 * sin(uTime * 0.07 + fi))),
                      0.2 + 0.6 * fract(fi * 0.61 + 0.03 * uTime * (0.5 + 0.1 * fi)));
        float d = length(p - c);
        vec3 tint = 0.5 + 0.5 * cos(6.2831 * (fi * 0.17 + vec3(0.0, 0.33, 0.67)));
        col += tint * 0.12 * exp(-d * d * 9.0);
    }

    // Twinkling specks.
    vec2 g = p * 40.0;
    vec2 cell = floor(g);
    vec2 h = hash22(cell);
    float spark = smoothstep(0.08, 0.0, length(fract(g) - h)) * step(0.82, hash12(cell + 7.0));
    col += vec3(0.9, 0.9, 1.0) * spark * (0.4 + 0.6 * sin(uTime * 2.0 + h.x * 30.0)) * 0.5;

    // A soft glowing floor line.
    col += vec3(0.5, 0.3, 0.9) * exp(-pow((vUv.y - 0.16) * 14.0, 2.0)) * 0.25;
    // Gentle vignette.
    vec2 q = vUv - 0.5;
    col *= 1.0 - dot(q, q) * 0.7;
    fragColor = vec4(col, 1.0);
}
