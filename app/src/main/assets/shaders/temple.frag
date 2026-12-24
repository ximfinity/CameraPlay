#version 300 es
precision highp float;
#include "noise.glsl"

// TEMPLE QUEST BACKDROPS, one per challenge (uScene):
//   0 the river crossing: jungle bank, a far temple, rippling water
//   1 the temple wall: stone blocks with moss and vines, scrolling down as the player climbs
//   2 the boulder run: a torch-lit stone corridor in one-point perspective (matches TempleGame)
//   3 the statue room: carved walls, torches and a stone door that slides up (uDoor)

in vec2 vUv;
out vec4 fragColor;
uniform float uTime;
uniform float uAspect;
uniform float uScene;
uniform float uClimb;
uniform float uScroll;
uniform float uDoor;
uniform float uLean;

const float HORIZON = 0.58;
const float FLOOR_DROP = 0.55;
const float WALL_U = 0.78;

vec3 stone(vec2 q, float seed) {
    // Staggered blocks with mortar, per-block tint and grain.
    vec2 b = vec2(q.x / 0.17 + 0.5 * mod(floor(q.y / 0.09), 2.0), q.y / 0.09);
    vec2 id = floor(b);
    vec2 f = fract(b);
    float edge = min(min(f.x, 1.0 - f.x) * 0.17, min(f.y, 1.0 - f.y) * 0.09);
    float tint = hash12(id + seed);
    vec3 c = mix(vec3(0.42, 0.38, 0.32), vec3(0.58, 0.53, 0.44), tint);
    c *= 0.85 + 0.3 * fbm2(q * 18.0 + seed, 3);
    float moss = smoothstep(0.15, 0.6, fbm2(q * 3.0 + seed * 1.7, 4));
    c = mix(c, vec3(0.25, 0.42, 0.18), moss * 0.55);
    c *= mix(0.35, 1.0, smoothstep(0.0, 0.008, edge));
    return c;
}

vec3 riverScene(vec2 p) {
    float y = vUv.y;
    vec3 col = mix(vec3(0.98, 0.88, 0.62), vec3(0.45, 0.72, 0.95), smoothstep(0.5, 1.0, y));
    // The sun and soft clouds.
    vec2 sun = vec2(uAspect * 0.22, 0.86);
    col += vec3(1.0, 0.9, 0.6) * exp(-length(p - sun) * 9.0) * 0.8;
    col = mix(col, vec3(1.0), smoothstep(0.55, 0.8, fbm2(vec2(p.x * 2.0 + uTime * 0.02, y * 5.0), 4)) * 0.5 * smoothstep(0.65, 0.9, y));
    // A stepped temple far away on the far bank.
    float tx = uAspect * 0.84;
    float steps = floor((y - 0.5) / 0.035);
    float halfW = 0.16 - steps * 0.022;
    if (y > 0.5 && y < 0.78 && abs(p.x - tx) < halfW) col = mix(vec3(0.5, 0.45, 0.38), vec3(0.36, 0.33, 0.3), fract((y - 0.5) / 0.035));
    // Jungle hills.
    float hill = 0.5 + 0.07 * fbm2(vec2(p.x * 1.6, 1.0), 4) + 0.04 * sin(p.x * 3.0);
    if (y < hill) col = mix(vec3(0.08, 0.3, 0.12), vec3(0.15, 0.42, 0.18), fbm2(p * 12.0, 3));
    // The river.
    float shore = 0.44 + 0.01 * sin(p.x * 9.0);
    if (y < shore) {
        float depth = (shore - y) / shore;
        vec3 water = mix(vec3(0.25, 0.6, 0.62), vec3(0.08, 0.32, 0.42), depth);
        float rip = sin(p.x * 40.0 + uTime * 2.0 + snoise(p * vec2(6.0, 30.0) + uTime * 0.3) * 3.0) * 0.5 + 0.5;
        water += vec3(0.3, 0.4, 0.4) * pow(rip, 8.0) * (1.0 - depth * 0.6) * 0.5;
        col = water;
    }
    // Muddy banks at both ends.
    float bankL = uAspect * 0.07 + 0.03 * snoise(vec2(y * 8.0, 2.0));
    float bankR = uAspect * 0.93 + 0.03 * snoise(vec2(y * 8.0, 5.0));
    if (y < 0.46 && (p.x < bankL || p.x > bankR)) col = mix(vec3(0.42, 0.32, 0.18), vec3(0.2, 0.42, 0.15), smoothstep(0.25, 0.45, y));
    // Hanging vines from the top.
    for (int i = 0; i < 5; i++) {
        float fi = float(i);
        float vx = uAspect * (0.08 + fi * 0.21) + 0.02 * sin(uTime * 0.7 + fi);
        float len = 0.12 + 0.12 * hash12(vec2(fi, 3.0));
        float d = sdSegment(p, vec2(vx, 1.02), vec2(vx + 0.01 * sin(uTime + fi), 1.0 - len));
        col = mix(col, vec3(0.12, 0.35, 0.1), 1.0 - smoothstep(0.004, 0.007, d));
    }
    return col;
}

vec3 wallScene(vec2 p) {
    vec2 q = vec2(p.x - uAspect * 0.5, p.y + uClimb);
    vec3 col = stone(q, 1.0);
    // Two long vines.
    for (int i = 0; i < 2; i++) {
        float vx = (float(i) - 0.5) * uAspect * 0.8 + 0.02 * sin(q.y * 6.0 + float(i));
        float d = abs(q.x - vx);
        col = mix(col, vec3(0.16, 0.38, 0.12), 1.0 - smoothstep(0.006, 0.01, d));
        float leaf = step(0.7, fract(q.y * 7.0 + float(i) * 0.3)) * (1.0 - smoothstep(0.0, 0.03, d - 0.005));
        col = mix(col, vec3(0.22, 0.5, 0.18), leaf * 0.8);
    }
    // Sunlight from above, shade below.
    col *= 0.75 + 0.35 * vUv.y;
    return col;
}

vec3 corridorScene(vec2 p) {
    float cx = uAspect * 0.5 - uLean * 0.15;
    float dx = abs(p.x - cx);
    float sw = dx / WALL_U;                         // scale where this pixel's column meets a wall
    float sf = (HORIZON - vUv.y) / FLOOR_DROP;      // scale where it meets the floor
    float sc = (vUv.y - HORIZON) / 0.42;            // ... or the ceiling
    vec3 col;
    float s;
    float zPos = 0.0;
    if (sf > sw && sf > 0.0) {
        s = sf;
        float d = (1.0 / s - 1.0) / 7.0;
        zPos = d * 8.0 + uScroll * 3.3;
        vec2 uv = vec2((p.x - cx) / s, zPos);
        vec2 t = fract(uv * vec2(2.6, 1.0));
        float tileVar = hash12(floor(uv * vec2(2.6, 1.0)));
        col = mix(vec3(0.32, 0.27, 0.21), vec3(0.49, 0.42, 0.32), tileVar);
        col *= 0.88 + 0.22 * fbm2(uv * 3.5, 3);
        float mortar = smoothstep(0.0, 0.055, min(min(t.x, 1.0 - t.x), min(t.y, 1.0 - t.y)));
        col *= mix(0.38, 1.0, mortar);
        // Subtle moss along the wall baseboards.
        float edgeMoss = smoothstep(0.55, 0.78, abs((p.x - cx) / s));
        col = mix(col, vec3(0.18, 0.32, 0.14), edgeMoss * 0.45);
        // Warm torchlight pools cast down onto the cobblestones!
        float tz = fract(zPos / 3.0);
        float flick = 0.85 + 0.15 * sin(uTime * 13.0 + floor(zPos / 3.0) * 7.0);
        float wallNear = smoothstep(0.2, 0.78, abs((p.x - cx) / s));
        float floorGlow = exp(-pow((tz - 0.5) * 4.2, 2.0)) * wallNear;
        col += vec3(0.85, 0.45, 0.14) * floorGlow * flick * 0.42;
    } else if (sc > sw && sc > 0.0) {
        s = sc;
        zPos = ((1.0 / s - 1.0) / 7.0) * 8.0 + uScroll * 3.3;
        float beam = smoothstep(0.08, 0.0, abs(fract(zPos / 3.0) - 0.5));
        col = vec3(0.15, 0.12, 0.09) * (0.8 + 0.35 * fbm2(vec2(p.x / s, zPos * 0.4), 3));
        col = mix(col, vec3(0.24, 0.19, 0.13), beam * 0.65);
    } else {
        s = max(sw, 1e-3);
        float d = (1.0 / s - 1.0) / 7.0;
        zPos = d * 8.0 + uScroll * 3.3;
        float wy = (vUv.y - HORIZON) / s;
        vec2 q = vec2(zPos, wy * 0.6);
        col = stone(q * vec2(0.18, 1.0), 4.0) * 0.88;
        // Carved golden Mayan relief band along the upper corridor wall.
        if (abs(wy - 0.25) < 0.032) {
            float glyph = 0.78 + 0.22 * sin(zPos * 16.0);
            col = mix(col, vec3(0.76, 0.60, 0.26) * glyph, 0.65);
        }
        // Wall sconces & flickering torches every 3 meters!
        float tz = fract(zPos / 3.0);
        float tid = floor(zPos / 3.0);
        float flick = 0.84 + 0.16 * sin(uTime * 14.0 + tid * 7.0) * cos(uTime * 8.3 + tid);
        vec2 tp = vec2((tz - 0.5) * 2.4, wy - 0.10);
        // Bronze torch bracket below flame.
        if (abs(tp.x) < 0.06 && tp.y < 0.0 && tp.y > -0.14) {
            col = vec3(0.24, 0.17, 0.10);
        }
        // Warm radial torch glow illuminating nearby stones.
        float glow = exp(-dot(tp * vec2(2.6, 4.2), tp * vec2(2.6, 4.2)));
        col += vec3(1.0, 0.52, 0.16) * glow * flick * 0.95;
        // Bright teardrop flame core.
        float flame = length((tp - vec2(sin(uTime * 16.0 + tid) * 0.015, 0.035)) * vec2(5.5, 3.2));
        float fMask = 1.0 - smoothstep(0.18, 0.36, flame / flick);
        col = mix(col, vec3(1.0, 0.92, 0.45), fMask);
    }
    // Atmospheric distance depth: dark cavern fading into a mysterious warm golden exit glow!
    float far = clamp(1.0 - s, 0.0, 1.0);
    vec3 fogCol = vec3(0.06, 0.04, 0.03);
    col = mix(col, fogCol, smoothstep(0.50, 0.94, far));
    float exitGlow = exp(-length((p - vec2(cx, HORIZON)) * vec2(2.4, 3.4)) * 3.2);
    col += vec3(1.0, 0.72, 0.28) * exitGlow * 0.42;
    // Floating golden fire embers drifting upward in the torchlit air!
    vec2 eg = p * 22.0 + vec2(sin(uTime * 0.7) * 0.4, -uTime * 1.4);
    vec2 ec = floor(eg);
    vec2 eh = hash22(ec);
    float ember = smoothstep(0.12, 0.02, length(fract(eg) - eh)) * step(0.88, hash12(ec + 9.0));
    col += vec3(1.0, 0.75, 0.28) * ember * (0.55 + 0.45 * sin(uTime * 8.0 + eh.x * 20.0));
    // Subtle corner vignette for dramatic corridor immersion.
    vec2 qv = vUv - 0.5;
    col *= 1.0 - dot(qv, qv) * 0.55;
    return col;
}

vec3 roomScene(vec2 p) {
    float y = vUv.y;
    float floorY = 0.27;
    vec3 col;
    if (y > floorY) {
        col = stone(vec2(p.x * 0.8, y * 0.8), 7.0) * 0.8;
        // Carved band.
        if (abs(y - 0.82) < 0.025) col = mix(col, vec3(0.55, 0.45, 0.25), 0.6) * (0.85 + 0.15 * sin(p.x * 90.0));
        // The stone door behind the pedestal, sliding up to show the treasure's glow.
        float dx = uAspect * 0.52;
        float door = step(abs(p.x - dx), 0.14) * step(y, 0.74);
        if (door > 0.5) {
            float slabBottom = floorY + uDoor * 0.47;
            if (y < slabBottom) {
                col = mix(vec3(1.0, 0.75, 0.25), vec3(1.0, 0.95, 0.7), smoothstep(floorY, 0.7, y));
                col += 0.3 * sin(p.x * 60.0 + uTime * 3.0) * vec3(0.3, 0.2, 0.0);
            } else {
                col = vec3(0.3, 0.27, 0.23) * (0.8 + 0.3 * fbm2(p * 20.0, 3));
                // A carved monkey face on the door.
                vec2 f = (p - vec2(dx, 0.56 + uDoor * 0.47)) / 0.06;
                float face = length(f) - 1.0;
                col = mix(col, vec3(0.42, 0.37, 0.3), 1.0 - smoothstep(0.0, 0.1, abs(face) - 0.08));
            }
        }
        // Door frame.
        float frame = abs(abs(p.x - dx) - 0.15);
        if (frame < 0.012 && y < 0.76) col = vec3(0.25, 0.22, 0.18);
    } else {
        // Floor tiles, receding.
        float s = (floorY - y + 0.05);
        vec2 uv = vec2((p.x - uAspect * 0.5) / s * 0.05, 0.02 / s);
        vec2 t = fract(uv * 3.0);
        col = mix(vec3(0.38, 0.33, 0.26), vec3(0.5, 0.44, 0.34), hash12(floor(uv * 3.0)));
        col *= mix(0.5, 1.0, smoothstep(0.0, 0.06, min(min(t.x, 1.0 - t.x), min(t.y, 1.0 - t.y))));
        col *= 0.7 + 0.3 * (floorY - y) / floorY;
    }
    // Torches on both sides.
    for (int i = 0; i < 2; i++) {
        vec2 tp = vec2(uAspect * (i == 0 ? 0.1 : 0.9), 0.62);
        float flick = 0.85 + 0.15 * sin(uTime * 11.0 + float(i) * 3.0);
        col += vec3(1.0, 0.55, 0.2) * exp(-length(p - tp) * 5.0) * 0.6 * flick;
        float flame = length((p - tp - vec2(0.0, 0.02)) * vec2(1.0, 0.6)) - 0.02 * flick;
        col = mix(col, vec3(1.0, 0.8, 0.3), 1.0 - smoothstep(0.0, 0.008, flame));
        float stick = sdSegment(p, tp - vec2(0.0, 0.08), tp);
        col = mix(col, vec3(0.3, 0.2, 0.1), 1.0 - smoothstep(0.006, 0.009, stick));
    }
    // A shaft of light from above, and the treasure glow when the door opens.
    float shaft = smoothstep(0.12, 0.0, abs((p.x - uAspect * 0.3) + (y - 1.0) * 0.5)) * smoothstep(0.2, 1.0, y);
    col += vec3(1.0, 0.95, 0.75) * shaft * 0.12;
    col += vec3(1.0, 0.8, 0.3) * uDoor * exp(-length(p - vec2(uAspect * 0.52, 0.45)) * 3.0) * 0.4;
    vec2 q = vUv - 0.5;
    col *= 1.0 - dot(q, q) * 0.8;
    return col;
}

void main() {
    vec2 p = vec2(vUv.x * uAspect, vUv.y);
    vec3 col;
    if (uScene < 0.5) col = riverScene(p);
    else if (uScene < 1.5) col = wallScene(p);
    else if (uScene < 2.5) col = corridorScene(p);
    else col = roomScene(p);
    fragColor = vec4(col, 1.0);
}
