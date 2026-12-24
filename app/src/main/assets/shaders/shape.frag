#version 300 es
precision highp float;
#include "noise.glsl"

// GAME SHAPES (pairs with sprite.vert). vParams.x selects the shape (see Shapes in CameraGame.kt);
// .y/.z/.w are per-shape parameters. Output is premultiplied: alpha covers, rgb adds light.
in vec2 vLocal;
in vec4 vColor;
in vec4 vParams;
out vec4 fragColor;
uniform float uTime;

// Anti-aliasing width in local units, computed once in main() outside any branch.
float AA = 0.01;

float fillD(float d) { return 1.0 - smoothstep(-AA, AA, d); }

float sdBox(vec2 p, vec2 b, float r) {
    vec2 q = abs(p) - b + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

float sdEll(vec2 p, vec2 r) { return (length(p / r) - 1.0) * min(r.x, r.y); }

float starD(vec2 p, float inner) {
    float r = length(p);
    float an = atan(p.y, p.x) - 1.5708;
    float rs = mix(inner, 1.0, pow(0.5 + 0.5 * cos(5.0 * an), 3.0));
    return r - rs;
}

// A capsule along x filling the sprite: radius t (fraction of the half-size).
float capsuleD(vec2 p, float t) {
    return sdSegment(p, vec2(-1.0 + t, 0.0), vec2(1.0 - t, 0.0)) - t;
}

void main() {
    AA = max(length(fwidth(vLocal)) * 0.75, 1e-4);
    vec2 p = vLocal;
    float r = length(p);
    int type = int(vParams.x + 0.5);
    vec3 col = vColor.rgb;
    float a = 0.0;

    if (type == 0) {            // disc with soft inner shading
        a = fillD(r - 0.96);
        col *= 0.85 + 0.2 * (1.0 - r);
    } else if (type == 1) {     // ring; p1 = thickness (fraction of radius)
        float t = vParams.y;
        a = fillD(abs(r - (0.96 - t * 0.5)) - t * 0.5);
    } else if (type == 4) {     // progress ring; p1 = fill 0..1 (clockwise from the top)
        float ang = fract(0.25 - atan(p.y, p.x) / 6.2831853);
        a = fillD(abs(r - 0.85) - 0.11) * step(ang, vParams.y);
    } else if (type == 5) {     // five-point star
        a = fillD(starD(p, 0.42) * 0.95);
    } else if (type == 11 || type == 26 || type == 25) {
        float g;
        if (type == 25) {       // glowing stick: a capsule with a bright core and soft halo
            float t = vParams.y;
            float d = capsuleD(p, t) / t; // 0 at the edge, -1 at the core
            g = exp(-max(d + 1.0, 0.0) * 2.2) * (1.0 - smoothstep(-0.1, 0.25, d));
            g += 0.6 * (1.0 - smoothstep(-1.0, -0.35, d));
        } else if (type == 26) { // glowing dot
            g = exp(-r * r * 3.0) * (1.0 - smoothstep(0.7, 1.0, r)) + 0.6 * (1.0 - smoothstep(0.35, 0.5, r));
        } else {                 // soft glow (additive)
            g = exp(-r * r * 4.0) * (1.0 - smoothstep(0.8, 1.0, r));
            fragColor = vec4(col * g * vColor.a, 0.0);
            return;
        }
        a = clamp(g, 0.0, 1.0) * 0.7;
        fragColor = vec4(col * g * vColor.a, a * vColor.a);
        return;
    } else if (type == 20) {    // optic-green ball with white stitched seams; p1 = spin
        a = fillD(r - 0.97);
        vec3 n = vec3(p, sqrt(max(1.0 - r * r, 0.0)));
        float light = 0.35 + 0.75 * max(dot(n, normalize(vec3(-0.4, 0.6, 0.7))), 0.0);
        col = vec3(0.55, 0.92, 0.18) * light;
        // Two seam curves on the visible hemisphere, rotating with the spin.
        float s = vParams.y;
        vec2 q = rotate2(p, s);
        float seam1 = abs(length(q - vec2(-1.15, 0.0)) - 0.78);
        float seam2 = abs(length(q - vec2(1.15, 0.0)) - 0.78);
        float seam = min(seam1, seam2);
        float stitch = step(0.5, fract(atan(q.y, q.x + sign(q.x) * 1.15) * 9.0));
        col = mix(col, vec3(1.0, 1.0, 0.97) * (0.4 + 0.7 * light), (1.0 - smoothstep(0.035, 0.075, seam)) * (0.65 + 0.35 * stitch) * step(r, 0.95));
        col += vec3(1.0) * exp(-dot(p - vec2(-0.35, 0.4), p - vec2(-0.35, 0.4)) * 14.0) * 0.35;
    } else if (type == 21) {    // solid capsule
        float t = vParams.y;
        float d = capsuleD(p, t);
        a = fillD(d);
        col *= 0.8 + 0.25 * (1.0 - abs(p.y) / t);
    } else if (type == 23) {    // wooden bat, handle at -x, barrel at +x
        float t = vParams.y;
        float k = clamp((p.x + 1.0) * 0.5, 0.0, 1.0);
        float rad = t * mix(0.45, 1.0, smoothstep(0.25, 0.75, k));
        float body = abs(p.y) - rad;
        body = max(body, abs(p.x) - (1.0 - t * 0.5));
        float knob = length(p - vec2(-1.0 + t * 0.6, 0.0)) - t * 0.65;
        float cap = length(vec2(max(p.x - (1.0 - t * 1.5), 0.0), p.y)) - t;
        float d = min(min(body, knob), max(cap, -p.x));
        a = fillD(d);
        float grain = 0.92 + 0.08 * sin(p.x * 40.0 + snoise(p * vec2(3.0, 30.0)) * 2.0);
        col = vColor.rgb * grain * (0.7 + 0.45 * (1.0 - abs(p.y) / max(rad, 1e-3)));
        // Black grip tape on the handle.
        col = mix(col, vec3(0.08), step(k, 0.3));
    } else if (type == 24) {    // bonus target: rings with a star; p1 = pop 0..1, p2 = golden
        float pop = vParams.y;
        float ring1 = abs(r - 0.82) - 0.1;
        float ring2 = abs(r - 0.52) - 0.08;
        vec2 q = rotate2(p, vParams.w);
        float star = starD(q / 0.38, 0.45) * 0.38;
        float d = min(min(ring1, ring2), star);
        a = fillD(d) * (1.0 - pop);
        vec3 base = vColor.rgb;
        col = (star < 0.0) ? vec3(1.0, 0.95, 0.6) : (ring2 < 0.0 ? vec3(1.0) : base);
        float shine = 0.5 + 0.5 * sin(uTime * 4.0 + atan(p.y, p.x) * 2.0);
        col *= 0.85 + 0.3 * shine * vParams.z + 0.15;
        // Bursting: a bright flash ring.
        if (pop > 0.0) {
            float burst = exp(-pow((r - pop * 1.0) * 8.0, 2.0)) * (1.0 - pop);
            col += vec3(1.0, 1.0, 0.8) * burst;
            a = max(a, burst);
        }
        // Thin white outline so targets read against the sky.
        a = max(a, fillD(abs(r - 0.93) - 0.02) * (1.0 - pop) * 0.9);
        if (abs(r - 0.93) < 0.03) col = vec3(1.0);
    } else if (type == 28) {    // rounded panel: full width, p1 = half-height, p2 = corner radius (fractions of size)
        float d = sdBox(p, vec2(1.0, vParams.y), vParams.z);
        a = fillD(d);
        col *= 0.9 + 0.2 * (p.y / max(vParams.y, 1e-3));
        // A lighter rim.
        col = mix(col, min(col * 1.8 + 0.15, vec3(1.0)), (1.0 - smoothstep(0.0, AA * 3.0, abs(d + AA * 2.0))) * vParams.w);
    } else if (type == 29) {    // soap bubble: thin bright rim, rainbow sheen, highlight; p1 = pop 0..1, p2 = rainbow
        float pop = vParams.y;
        float rim = 1.0 - smoothstep(0.0, 0.16, abs(r - 0.9));
        float fill = fillD(r - 0.96);
        float ang = atan(p.y, p.x) + vParams.w;
        vec3 sheen = 0.5 + 0.5 * cos(ang * 2.0 + r * 6.0 + vec3(0.0, 2.1, 4.2));
        col = mix(vColor.rgb, sheen, 0.35 + 0.45 * vParams.z);
        float hl = exp(-dot(p - vec2(-0.38, 0.4), p - vec2(-0.38, 0.4)) * 18.0);
        a = fill * (0.12 + 0.7 * rim) + hl * 0.8 * fill;
        col = col * (0.6 + 0.6 * rim) + vec3(1.0) * hl;
        if (pop > 0.0) {
            // Bursting: the rim breaks into a fading ring of droplets.
            float drops = step(0.55, fract(ang * 2.0));
            a = (1.0 - smoothstep(0.0, 0.1, abs(r - 0.9))) * drops * (1.0 - pop);
            col = vec3(1.0);
        }
    } else if (type == 30) {    // basketball: orange, pebbled, black seams; p1 = spin
        a = fillD(r - 0.97);
        vec3 n = vec3(p, sqrt(max(1.0 - r * r, 0.0)));
        float light = 0.35 + 0.75 * max(dot(n, normalize(vec3(-0.4, 0.6, 0.7))), 0.0);
        vec2 q = rotate2(p, vParams.y);
        col = vec3(0.95, 0.45, 0.12) * light * (0.92 + 0.08 * step(0.5, fract((q.x + q.y) * 18.0)));
        float seam = min(abs(q.x), abs(q.y));
        seam = min(seam, abs(length(q - vec2(-1.25, 0.0)) - 0.95));
        seam = min(seam, abs(length(q - vec2(1.25, 0.0)) - 0.95));
        col = mix(col, vec3(0.08, 0.05, 0.03), (1.0 - smoothstep(0.025, 0.05, seam)) * step(r, 0.96));
        col += vec3(1.0) * exp(-dot(p - vec2(-0.35, 0.4), p - vec2(-0.35, 0.4)) * 14.0) * 0.25;
    } else if (type == 31) {    // fruit; p1 = kind (0 melon, 1 orange, 2 apple, 3 lemon, 4 golden), p2 = 0 whole, 1/2 a half
        int kind = int(vParams.y + 0.5);
        int cut = int(vParams.z + 0.5);
        vec2 q = p;
        float d = r - 0.94;
        if (kind == 3) d = sdEll(p, vec2(0.96, 0.74));
        if (kind == 2) d = length(vec2(p.x * (1.0 + 0.12 * step(0.0, p.y) * (1.0 - abs(p.x))), p.y)) - 0.9 + 0.12 * exp(-p.x * p.x * 30.0) * step(0.0, p.y);
        vec3 skin;
        vec3 flesh;
        if (kind == 0) { skin = vec3(0.15, 0.55, 0.2); flesh = vec3(0.95, 0.25, 0.3); }
        else if (kind == 1) { skin = vec3(1.0, 0.55, 0.1); flesh = vec3(1.0, 0.7, 0.25); }
        else if (kind == 2) { skin = vec3(0.9, 0.12, 0.15); flesh = vec3(1.0, 0.95, 0.75); }
        else if (kind == 3) { skin = vec3(1.0, 0.88, 0.2); flesh = vec3(1.0, 0.97, 0.6); }
        else { skin = vec3(1.0, 0.8, 0.2); flesh = vec3(1.0, 0.92, 0.5); }
        if (cut == 0) {
            a = fillD(d);
            vec3 n = vec3(p, sqrt(max(1.0 - r * r, 0.0)));
            float light = 0.45 + 0.65 * max(dot(n, normalize(vec3(-0.4, 0.6, 0.7))), 0.0);
            col = skin * light;
            if (kind == 0) col *= 0.75 + 0.35 * step(0.5, fract(atan(p.y, p.x) * 2.2 + r * 0.6)); // stripes
            if (kind == 1 || kind == 3) col *= 0.93 + 0.07 * hash12(floor(p * 22.0));                 // dimples
            if (kind == 4) col = mix(col, vec3(1.0, 1.0, 0.8), (1.0 - smoothstep(0.0, 0.08, starD(p, 0.55))) * 0.35);
            col += vec3(1.0) * exp(-dot(p - vec2(-0.35, 0.4), p - vec2(-0.35, 0.4)) * 12.0) * 0.35;
        } else {
            // A half, cut along the local y axis, with the cut face turned to the viewer.
            float side = cut == 1 ? -1.0 : 1.0;
            a = fillD(max(d, -p.x * side));
            float rim = -d;
            col = mix(skin * 0.8, flesh, smoothstep(0.06, 0.12, rim));
            if (kind == 0) col = mix(col, vec3(0.95, 0.95, 0.85), (1.0 - smoothstep(0.1, 0.16, rim)) * smoothstep(0.06, 0.1, rim));
            if (kind == 0) col = mix(col, vec3(0.1), (1.0 - smoothstep(0.03, 0.05, length(fract(p * 4.0) - 0.5) * 0.25)) * step(0.25, rim));
            if (kind == 1 || kind == 3) col *= 0.85 + 0.15 * step(0.5, fract(atan(p.y, p.x) * 1.6));
            if (kind == 2) col = mix(col, vec3(0.35, 0.2, 0.1), 1.0 - smoothstep(0.03, 0.06, length(p - vec2(0.15 * side, 0.0)) - 0.05));
        }
        col *= 1.0 - 0.45 * (1.0 - smoothstep(0.0, 0.05, -d)); // dark outline
    } else if (type == 32) {    // prickly cactus ball: green with spikes and a little flower
        float an = atan(p.y, p.x);
        float spikes = 0.78 + 0.18 * pow(0.5 + 0.5 * cos(an * 14.0), 6.0);
        a = fillD(r - spikes);
        col = vec3(0.25, 0.65, 0.25) * (0.75 + 0.35 * (1.0 - r));
        col *= 0.88 + 0.12 * step(0.5, fract(an * 1.9));
        col = mix(col, vec3(0.95, 0.95, 0.85), step(0.79, r));
        float fl = length(p - vec2(0.0, 0.55));
        col = mix(col, vec3(1.0, 0.4, 0.7), 1.0 - smoothstep(0.12, 0.16, fl));
        col = mix(col, vec3(1.0, 0.9, 0.3), 1.0 - smoothstep(0.04, 0.07, fl));
    } else if (type == 27) {    // cartoon open hand; p1 = 1 mirrors
        vec2 q = p;
        if (vParams.y > 0.5) q.x = -q.x;
        float palm = sdBox(q - vec2(0.0, -0.25), vec2(0.42, 0.42), 0.25);
        float d = palm;
        for (int i = 0; i < 4; i++) {
            float fx = -0.3 + float(i) * 0.2;
            d = min(d, sdSegment(q, vec2(fx, 0.0), vec2(fx * 1.15, 0.72 - abs(float(i) - 1.5) * 0.12)) - 0.085);
        }
        d = min(d, sdSegment(q, vec2(0.35, -0.3), vec2(0.75, 0.1)) - 0.09);
        a = fillD(d);
        col *= 0.85 + 0.15 * (1.0 - r);
        a = max(a, fillD(abs(d + 0.02) - 0.02));
    } else if (type == 33) {    // dome / cap / hair crown: upper half of an ellipse; p1 = height/width (default 0.85), p2 = bottom curve
        float h = max(vParams.y, 0.2);
        float ell = sdEll(p, vec2(0.96, h));
        // Flat or gently curved bottom edge near y = 0 so it sits cleanly above the eyes.
        float bottom = -(p.y - vParams.z * p.x * p.x);
        float d = max(ell, bottom);
        a = fillD(d);
        float shade = 0.85 + 0.22 * clamp(p.y / h, 0.0, 1.0) - 0.12 * abs(p.x);
        col *= shade;
    } else if (type == 34) {    // curved smile arc; p1 = thickness (fraction of radius), p2 = curvature (positive = happy smile)
        float thick = max(vParams.y, 0.06);
        float curve = vParams.z;
        // Parabolic smile from x = -0.85 to +0.85, dipping by curve in the middle.
        float cx = clamp(p.x, -0.82, 0.82);
        float cy = curve * (cx * cx / (0.82 * 0.82) - 0.6);
        float d = length(p - vec2(cx, cy)) - thick;
        a = fillD(d);
    } else if (type == 35) {    // heart shape for Heart Eyes emoji and silly stickers
        vec2 q = vec2(abs(p.x), p.y * 0.95 + 0.55) * 0.68;
        float d;
        if (q.y + q.x > 1.0) {
            d = length(q - vec2(0.25, 0.75)) - 0.35355;
        } else {
            float m = 0.5 * max(q.x + q.y, 0.0);
            d = min(dot(q - vec2(0.0, 1.0), q - vec2(0.0, 1.0)), dot(q - vec2(m), q - vec2(m)));
            d = sqrt(d) * sign(q.x - q.y);
        }
        a = fillD(d);
        float hl = exp(-dot(p - vec2(-0.28, 0.25), p - vec2(-0.28, 0.25)) * 12.0);
        col = col * (0.82 + 0.22 * (1.0 - r)) + vec3(1.0) * hl * 0.35;
    }

    a *= vColor.a;
    fragColor = vec4(col * a, a);
}
