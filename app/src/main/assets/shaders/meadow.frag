#version 300 es
precision highp float;
#include "noise.glsl"

// BUBBLE POP BACKDROP: a sunny sky with drifting clouds over rolling green hills with flowers.

in vec2 vUv;
out vec4 fragColor;
uniform float uTime;
uniform float uAspect;

void main() {
    vec2 p = vec2(vUv.x * uAspect, vUv.y);
    float y = vUv.y;
    vec3 col = mix(vec3(0.75, 0.9, 1.0), vec3(0.3, 0.6, 0.98), smoothstep(0.2, 1.0, y));
    vec2 sun = vec2(uAspect * 0.85, 0.85);
    float sd = length(p - sun);
    col += vec3(1.0, 0.95, 0.7) * (exp(-sd * 6.0) * 0.6 + (1.0 - smoothstep(0.06, 0.065, sd)) * 0.6);
    float cl = fbm2(vec2(p.x * 1.5 + uTime * 0.015, y * 4.0), 5);
    col = mix(col, vec3(1.0), smoothstep(0.45, 0.75, cl) * smoothstep(0.45, 0.8, y) * 0.85);
    // Two layers of hills.
    float h1 = 0.3 + 0.06 * sin(p.x * 2.2 + 1.0) + 0.03 * sin(p.x * 5.1);
    float h2 = 0.18 + 0.05 * sin(p.x * 3.1 + 2.0) + 0.02 * sin(p.x * 7.3);
    if (y < h1) col = mix(vec3(0.35, 0.7, 0.32), vec3(0.45, 0.78, 0.38), fbm2(p * 6.0, 3));
    if (y < h2) {
        col = mix(vec3(0.3, 0.62, 0.25), vec3(0.42, 0.75, 0.3), fbm2(p * 9.0, 3));
        vec2 g = p * vec2(30.0, 30.0);
        vec2 id = floor(g);
        float f = step(0.85, hash12(id)) * (1.0 - smoothstep(0.12, 0.2, length(fract(g) - 0.5)));
        vec3 petal = 0.6 + 0.4 * cos(6.28 * (hash12(id + 3.0) + vec3(0.0, 0.33, 0.67)));
        col = mix(col, petal, f);
    }
    fragColor = vec4(col, 1.0);
}
