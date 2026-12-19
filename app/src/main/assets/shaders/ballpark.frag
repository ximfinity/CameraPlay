#version 300 es
precision highp float;
#include "noise.glsl"

// THE BALLPARK, ray-traced per pixel: sky, outfield stands with a crowd, the outfield fence, and a
// kid-sized diamond (mowed grass, dirt infield, chalk lines, bases), plus the ball's shadow.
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
uniform vec4 uBall; // xyz position, w = visible

const float BASE = 18.29;      // 60 ft base paths (Little League)
const float MOUND_Z = 14.0;
const float STANDS_SLOPE = 0.62;
const float STANDS_DEPTH = 34.0;
const vec3 SUN = normalize(vec3(-0.35, 0.55, 0.75));

vec3 sky(vec3 d) {
    float h = clamp(d.y, 0.0, 1.0);
    vec3 col = mix(vec3(0.62, 0.8, 0.98), vec3(0.2, 0.45, 0.88), pow(h, 0.6));
    float sun = max(dot(d, SUN), 0.0);
    col += vec3(1.0, 0.9, 0.7) * (pow(sun, 400.0) * 3.0 + pow(sun, 12.0) * 0.25);
    // Puffy clouds drifting on a high plane.
    if (d.y > 0.02) {
        vec2 q = d.xz / (d.y + 0.08) * 1.3 + vec2(uTime * 0.02, 0.0);
        float c = fbm2(q * 0.6, 4) * 0.5 + 0.5;
        c = smoothstep(0.55, 0.85, c) * smoothstep(0.02, 0.2, d.y);
        col = mix(col, vec3(1.0), c * 0.85);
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

    // Grass: mowed checkerboard in fair territory, a little noise everywhere.
    float n = hash12(floor(g * 3.0)) * 0.06 + snoise(g * 0.15) * 0.05;
    vec3 grass = vec3(0.23, 0.56, 0.2) * (0.95 + n);
    vec2 uv = vec2(g.x + g.y, g.y - g.x) * 0.7071; // diamond-aligned axes: 1st base along u, 3rd along v
    if (fair) {
        float checker = mod(floor(uv.x / 4.5) + floor(uv.y / 4.5), 2.0);
        grass *= mix(0.9, 1.08, checker);
    } else {
        grass *= 0.9;
    }
    vec3 col = grass;

    // Dirt: infield arc around the mound, base paths, home plate circle, mound, warning track.
    vec3 dirt = vec3(0.72, 0.5, 0.32) * (0.92 + hash12(floor(g * 8.0)) * 0.12);
    float arc = length(g - vec2(0.0, MOUND_Z)) - 15.2;
    float innerGrass = sdBox2(uv - vec2(BASE * 0.5), vec2(BASE * 0.5 - 1.3));
    float infield = max(arc, -innerGrass);
    infield = max(infield, abs(spray) - 47.0); // stays between the foul lines (plus a little)
    float home = r - 3.6;
    float mound = length(g - vec2(0.0, MOUND_Z)) - 2.6;
    float track = uFenceR - 3.2 - r;
    float d = min(min(infield, home), min(mound, track));
    col = mix(col, dirt, 1.0 - smoothstep(-aa, aa, d));
    col = mix(col, dirt * 1.08, 1.0 - smoothstep(-aa, aa, mound + 0.5));

    // Chalk: foul lines to the fence, batter's boxes, bases, home plate, the pitching rubber.
    float lines = 0.0;
    if (uv.x > 0.0) lines = max(lines, chalk(uv.y, 0.06, aa));
    if (uv.y > 0.0) lines = max(lines, chalk(uv.x, 0.06, aa));
    for (int s = 0; s < 2; s++) {
        float side = s == 0 ? -1.0 : 1.0;
        float box = sdBox2(g - vec2(side * 0.85, 0.0), vec2(0.45, 0.9));
        lines = max(lines, chalk(box, 0.04, aa));
    }
    // Home plate: front edge on z = 0 facing the pitcher, point toward the catcher.
    float plate = max(max(abs(g.x) - 0.215, g.y), (abs(g.x) - g.y - 0.43) * 0.7071);
    lines = max(lines, 1.0 - smoothstep(-aa, aa, plate));
    vec2 bases[3];
    bases[0] = vec2(BASE, 0.0); bases[1] = vec2(BASE, BASE); bases[2] = vec2(0.0, BASE);
    for (int i = 0; i < 3; i++) {
        lines = max(lines, 1.0 - smoothstep(-aa, aa, sdBox2(uv - bases[i], vec2(0.19))));
    }
    lines = max(lines, 1.0 - smoothstep(-aa, aa, sdBox2(g - vec2(0.0, MOUND_Z + 0.3), vec2(0.3, 0.07))));
    col = mix(col, vec3(0.97), lines * (r < uFenceR - 0.1 ? 1.0 : 0.0));

    // The ball's shadow, softer and fainter the higher it flies.
    if (uBall.w > 0.5) {
        float h = max(uBall.y, 0.0);
        float rad = 0.11 + h * 0.03;
        float sh = 1.0 - smoothstep(rad * 0.4, rad, length(g - uBall.xz));
        col *= 1.0 - sh * 0.5 / (1.0 + h * 0.25);
    }

    // Sunlight and a little haze with distance.
    col *= 0.9 + 0.15 * SUN.y;
    return col;
}

vec3 stands(vec3 p, float ang) {
    // Behind center field: the dark "batter's eye", so the pitch stands out against it.
    if (abs(ang) < 0.022) return vec3(0.05, 0.2, 0.12) * (0.9 + 0.1 * smoothstep(0.0, 20.0, p.y));

    // Fans in rows of seats: one cell per seat, a body and a head in each filled one.
    vec2 cell = vec2(ang * 360.0, (p.y - uFenceH) / 0.9);
    vec2 id = floor(cell);
    vec2 f = fract(cell);
    float fw = max(fwidth(cell.x), fwidth(cell.y));
    vec3 seat = vec3(0.1, 0.16, 0.36) * (0.85 + 0.15 * f.y);
    float filled = step(0.3, hash12(id));
    float hue = hash12(id + 17.0);
    vec3 shirt = hue < 0.35 ? vec3(0.85, 0.15, 0.18) : hue < 0.55 ? vec3(0.95) : hue < 0.7 ? vec3(0.2, 0.4, 0.9)
        : 0.35 + 0.6 * vec3(hash12(id + 3.0), hash12(id + 5.0), hash12(id + 9.0));
    float tone = hash12(id + 23.0);
    vec3 skin = mix(vec3(0.98, 0.8, 0.65), vec3(0.45, 0.28, 0.18), tone);
    // A wave goes round the stadium every so often: fans jump up as it passes.
    float wave = exp(-pow(mod(ang * 8.0 - uTime * 0.9, 24.0) - 12.0, 2.0) * 0.5);
    float lift = 0.18 * wave + 0.03 * sin(uTime * 4.0 + id.x * 1.7 + id.y);
    float body = step(abs(f.x - 0.5), 0.33) * step(f.y, 0.5 + lift);
    float head = 1.0 - smoothstep(0.15, 0.2, length(f - vec2(0.5, 0.7 + lift)));
    vec3 col = seat;
    col = mix(col, shirt, body * filled);
    col = mix(col, skin, head * filled);
    // Far away, a cell is a pixel or less: use its average colour instead of shimmering noise.
    vec3 avg = mix(seat, mix(shirt, skin, 0.25), filled * 0.55);
    col = mix(col, avg, smoothstep(0.25, 0.6, fw));
    // Aisles between sections.
    col = mix(col, vec3(0.55, 0.57, 0.6), step(0.975, fract(ang * 12.0)) * 0.8);
    // Shade toward the top rows (the roof's shadow).
    col *= 0.7 + 0.3 * smoothstep(STANDS_DEPTH * STANDS_SLOPE, 0.0, p.y - uFenceH);
    return col;
}

void main() {
    vec2 ndc = vUv * 2.0 - 1.0;
    vec3 d = normalize(uCamFwd + ndc.x * uAspect * uTanHalfFov * uCamRight + ndc.y * uTanHalfFov * uCamUp);
    vec3 o = uCamPos;
    vec3 col;

    // Ground inside the fence?
    float tg = d.y < -1e-4 ? -o.y / d.y : 1e9;
    vec3 pg = o + d * tg;
    if (tg < 1e8 && length(pg.xz) < uFenceR) {
        col = ground(pg);
        col = mix(col, sky(vec3(d.x, 0.05, d.z)), clamp(tg / 260.0, 0.0, 0.35));
    } else {
        // The fence: the far root of the ray with the cylinder r = uFenceR.
        vec2 oxz = o.xz;
        vec2 dxz = d.xz;
        float a = dot(dxz, dxz);
        float b = dot(oxz, dxz);
        float c = dot(oxz, oxz) - uFenceR * uFenceR;
        float disc = b * b - a * c;
        float tf = (-b + sqrt(max(disc, 0.0))) / max(a, 1e-6);
        vec3 pf = o + d * tf;
        float ang = atan(pf.x, pf.z) / 6.2831853;
        if (pf.y < uFenceH && pf.y > -0.5) {
            float pad = 0.85 + 0.15 * step(0.5, fract(ang * 180.0));
            col = vec3(0.07, 0.3, 0.2) * pad;
            col = mix(col, vec3(1.0, 0.85, 0.15), smoothstep(uFenceH - 0.16, uFenceH - 0.1, pf.y));
        } else {
            // Stands: a cone rising away from the fence. Bisection between the fence and the back row.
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
                col = stands(ps, atan(ps.x, ps.z) / 6.2831853);
                col = mix(col, sky(vec3(d.x, 0.05, d.z)), clamp(hi / 400.0, 0.0, 0.25));
            } else {
                col = sky(d);
                // The stadium's roof rim just above the back row.
                float rimY = topY + 2.0;
                vec3 pr = o + d * tb;
                if (pr.y < rimY && pr.y > topY) col = vec3(0.85, 0.87, 0.9) * (0.8 + 0.2 * d.y);
            }
        }
    }

    // Gentle vignette.
    float v = 1.0 - 0.18 * dot(ndc * vec2(0.7, 1.0), ndc * vec2(0.7, 1.0));
    fragColor = vec4(col * v, 1.0);
}
