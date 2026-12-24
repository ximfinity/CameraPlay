#version 300 es
precision highp float;
// Silly Mirrors & Cameras: full-screen live camera funhouse distortions, Time-Warp Scans,
// freeze snaps, and wild lens filters (Quad Clone, Thermal, 8-Bit, Comic, Neon X-Ray, Ghost Trail).

in vec2 vUv;
out vec4 fragColor;

uniform sampler2D uTex;      // Live camera RGBA (rows top to bottom)
uniform sampler2D uScanTex;  // Frozen Time-Warp Scan, Freeze Snap, or Ghost Echo RGBA
uniform float uAspect;       // Screen width / height
uniform float uImgAspect;    // Camera image width / height
uniform float uTime;
uniform float uHasImage;     // 1.0 when camera texture is live, 0.0 for playful studio fallback
uniform float uEffect;       // Effect ID (0..7 mirrors, 10..14 scans, 20..26 emoji, 30..36 wild lenses)
uniform float uStrength;     // Difficulty scaling (Rookie 0.8, All-Star 1.0, Pro 1.3)
uniform vec4 uFace;          // (fx, fy, radius, hasFace) in screen UV (0..1)
uniform float uScanMode;     // 0=off, 1=H(L->R), 2=V(T->B), 3=Diag(\), 4=Diag(/), 5=Radial, 6=FullFreeze, 7=GhostEcho
uniform float uScanProgress; // 0..1 sweep progress
uniform float uFlash;        // 0..1 camera shutter flash

const float PI = 3.14159265;

// Cover-fit screen UV (0..1, bottom-to-top) -> image UV (0..1, bottom-to-top).
vec2 toImgUv(vec2 suv) {
    if (uAspect > uImgAspect) {
        float sy = uImgAspect / uAspect;
        return vec2(suv.x, (suv.y - 0.5) * sy + 0.5);
    } else {
        float sx = uAspect / uImgAspect;
        return vec2((suv.x - 0.5) * sx + 0.5, suv.y);
    }
}

// Playful animated studio scene used when no camera is attached so every mirror trick still works.
vec3 fallbackScene(vec2 uv) {
    vec2 p = (uv - 0.5) * vec2(uImgAspect, 1.0);
    // Carnival striped backdrop.
    float stripe = sin((uv.x * 14.0 + uv.y * 2.0) * PI);
    vec3 bg = mix(vec3(0.18, 0.25, 0.55), vec3(0.28, 0.38, 0.72), smoothstep(-0.2, 0.2, stripe));
    // Floor.
    if (uv.y < 0.22) bg = mix(vec3(0.45, 0.24, 0.55), vec3(0.6, 0.34, 0.65), step(0.5, fract(uv.x * 10.0)));
    // Friendly animated character silhouette in the center so distortions/scans are unmistakable.
    float sway = sin(uTime * 2.2) * 0.06;
    vec2 bodyC = vec2(sway, -0.14);
    float torso = length((p - bodyC) * vec2(1.4, 0.85)) - 0.22;
    vec2 headC = vec2(sway, 0.14 + sin(uTime * 4.4) * 0.015);
    float head = length(p - headC) - 0.14;
    if (torso < 0.0) bg = vec3(0.95, 0.35, 0.32);
    if (head < 0.0) {
        bg = vec3(0.98, 0.8, 0.64);
        // Eyes & smile.
        float eL = length(p - (headC + vec2(-0.045, 0.025)));
        float eR = length(p - (headC + vec2(0.045, 0.025)));
        if (eL < 0.02 || eR < 0.02) bg = vec3(0.1, 0.1, 0.15);
        float sm = abs(length(p - (headC + vec2(0.0, -0.02))) - 0.055);
        if (sm < 0.01 && p.y < headC.y - 0.02) bg = vec3(0.75, 0.15, 0.2);
    }
    return bg;
}

vec3 sampleCam(sampler2D tex, vec2 suv) {
    vec2 iuv = clamp(toImgUv(suv), vec2(0.002), vec2(0.998));
    if (uHasImage < 0.5) return fallbackScene(iuv);
    return texture(tex, vec2(iuv.x, 1.0 - iuv.y)).rgb;
}

float luma(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }

vec3 thermalPalette(float t) {
    vec3 c0 = vec3(0.05, 0.05, 0.35);
    vec3 c1 = vec3(0.55, 0.05, 0.72);
    vec3 c2 = vec3(0.95, 0.16, 0.12);
    vec3 c3 = vec3(1.00, 0.78, 0.08);
    vec3 c4 = vec3(1.00, 1.00, 0.92);
    if (t < 0.25) return mix(c0, c1, t * 4.0);
    if (t < 0.50) return mix(c1, c2, (t - 0.25) * 4.0);
    if (t < 0.78) return mix(c2, c3, (t - 0.50) / 0.28);
    return mix(c3, c4, (t - 0.78) / 0.22);
}

float scanCoord(vec2 suv, int mode) {
    if (mode == 1) return suv.x;
    if (mode == 2) return 1.0 - suv.y;
    if (mode == 3) return (suv.x + (1.0 - suv.y)) * 0.5;
    if (mode == 4) return ((1.0 - suv.x) + (1.0 - suv.y)) * 0.5;
    if (mode == 5) {
        vec2 d = (suv - 0.5) * vec2(uAspect, 1.0);
        float maxD = 0.5 * length(vec2(uAspect, 1.0));
        return length(d) / maxD;
    }
    return 0.0;
}

void main() {
    int eff = int(uEffect + 0.5);
    int scanMode = int(uScanMode + 0.5);
    vec2 uv = vUv;
    vec2 center = uFace.w > 0.5 ? uFace.xy : vec2(0.5, 0.56);
    float faceR = uFace.w > 0.5 ? clamp(uFace.z, 0.18, 0.45) : 0.32;

    // --- 1. UV Distortions (Funhouse Mirrors & Upside-Down) ---
    if (eff == 0) {
        // Giant Head: huge circular bobblehead bulge centered on the player's face!
        vec2 d = (uv - center) * vec2(uAspect, 1.0);
        float rad = faceR * 1.45;
        float dist = length(d);
        if (dist < rad) {
            float k = dist / rad;
            float power = 1.0 + 0.85 * uStrength;
            float nk = pow(k, power);
            uv = center + (d * (nk / max(k, 1e-4))) / vec2(uAspect, 1.0);
        }
    } else if (eff == 1) {
        // Pinch Face: tiny squeaky shrunken face centered on the player's face!
        vec2 d = (uv - center) * vec2(uAspect, 1.0);
        float rad = faceR * 1.45;
        float dist = length(d);
        if (dist < rad) {
            float k = dist / rad;
            float power = 1.0 / (1.0 + 0.95 * uStrength);
            float nk = pow(k, power);
            uv = center + (d * (nk / max(k, 1e-4))) / vec2(uAspect, 1.0);
        }
    } else if (eff == 2) {
        // Wiggly Wave: rubbery carnival underwater ripple.
        float amp = 0.032 * uStrength;
        uv.x += sin(uv.y * 14.0 + uTime * 4.5) * amp;
        uv.y += cos(uv.x * 11.0 - uTime * 3.8) * amp * 0.75;
    } else if (eff == 3) {
        // Swirl Vortex: hypnotic whirlpool twist!
        vec2 d = (uv - center) * vec2(uAspect, 1.0);
        float rad = 0.58;
        float dist = length(d);
        if (dist < rad) {
            float pct = (rad - dist) / rad;
            float theta = pct * pct * 3.8 * uStrength * (0.85 + 0.2 * sin(uTime * 2.0));
            float s = sin(theta);
            float c = cos(theta);
            d = vec2(d.x * c - d.y * s, d.x * s + d.y * c);
            uv = center + d / vec2(uAspect, 1.0);
        }
    } else if (eff == 4) {
        // Tall & Skinny: stretched spaghetti-monster mirror!
        float dx = uv.x - 0.5;
        float stretch = 1.0 + 0.95 * uStrength;
        uv.x = 0.5 + sign(dx) * pow(abs(dx) * 2.0, 1.0 / stretch) * 0.5;
        uv.y = 0.5 + (uv.y - 0.5) * (1.0 - 0.16 * uStrength);
    } else if (eff == 5) {
        // Wide & Squishy: classic fat pancake carnival mirror!
        float dx = uv.x - 0.5;
        float dy = uv.y - 0.5;
        float w = 1.0 + 0.85 * uStrength;
        uv.x = 0.5 + sign(dx) * pow(abs(dx) * 2.0, w) * 0.5;
        uv.y = 0.5 + dy * (1.0 + 0.45 * uStrength * (1.0 - abs(dx) * 1.2));
    } else if (eff == 6) {
        // Double Mirror: left half reflected onto right half for hilarious symmetry!
        uv.x = 0.5 - abs(uv.x - 0.5);
    } else if (eff == 7) {
        // Kaleidoscope: 6-slice spinning carnival mandala!
        vec2 d = (uv - 0.5) * vec2(uAspect, 1.0);
        float r = length(d);
        float a = atan(d.y, d.x) + uTime * 0.35 * uStrength;
        float slice = PI / 3.0;
        a = mod(a, slice * 2.0);
        if (a > slice) a = slice * 2.0 - a;
        vec2 kd = vec2(cos(a), sin(a)) * r;
        uv = 0.5 + kd / vec2(uAspect, 1.0);
    } else if (eff == 36) {
        // Upside-Down World!
        uv.y = 1.0 - uv.y;
    }

    // --- 2. Sample Live vs Frozen Scan / Freeze Snap / Ghost Echo ---
    vec3 col;
    float laserGlow = 0.0;

    if (scanMode >= 1 && scanMode <= 5) {
        float sc = scanCoord(vUv, scanMode);
        if (sc < uScanProgress) {
            col = sampleCam(uScanTex, uv);
        } else {
            col = sampleCam(uTex, uv);
        }
        // Glowing cyan-white Time-Warp laser line while sweeping.
        if (uScanProgress > 0.002 && uScanProgress < 0.998) {
            float dist = abs(sc - uScanProgress);
            laserGlow = exp(-dist * 210.0) + 0.45 * exp(-dist * 45.0);
            float shimmer = 0.85 + 0.15 * sin(uTime * 28.0 + (vUv.x + vUv.y) * 55.0);
            laserGlow *= shimmer;
        }
    } else if (scanMode == 6) {
        // Manual Freeze Snap: sample the frozen texture with the current distortion/lens!
        col = sampleCam(uScanTex, uv);
    } else if (scanMode == 7) {
        // Ghost Trail: blend live camera with trippy color-shifted trailing echo buffer!
        vec3 live = sampleCam(uTex, uv);
        vec3 echo = sampleCam(uScanTex, uv);
        vec3 diff = abs(live - echo);
        float motion = smoothstep(0.06, 0.28, luma(diff));
        vec3 ghostTint = vec3(
            0.5 + 0.5 * sin(uTime * 3.0),
            0.5 + 0.5 * sin(uTime * 3.0 + 2.1),
            0.5 + 0.5 * sin(uTime * 3.0 + 4.2)
        );
        col = mix(live, mix(echo, echo * 0.6 + ghostTint * 0.55, 0.55), 0.65 * clamp(0.35 + motion, 0.0, 1.0));
    } else {
        col = sampleCam(uTex, uv);
    }

    // --- 3. Wild Lens Color / Stylization Filters (30..34) ---
    if (eff == 30) {
        // Quad Clone (2x2 Warhol Pop-Art Grid)!
        vec2 q = fract(vUv * 2.0);
        vec2 cell = floor(vUv * 2.0);
        vec3 base = (scanMode == 6) ? sampleCam(uScanTex, q) : sampleCam(uTex, q);
        float g = luma(base);
        vec3 tint;
        if (cell.x < 0.5 && cell.y > 0.5) tint = vec3(1.0, 0.35, 0.72);      // Hot pink
        else if (cell.x > 0.5 && cell.y > 0.5) tint = vec3(0.28, 0.95, 1.0); // Electric cyan
        else if (cell.x < 0.5 && cell.y < 0.5) tint = vec3(1.0, 0.92, 0.28); // Sunshine yellow
        else tint = vec3(0.42, 1.0, 0.48);                                   // Neon lime
        col = mix(base, mix(tint * 0.25, tint * 1.15, smoothstep(0.12, 0.85, g)), 0.55);
        // Crisp white grid divider lines.
        float border = min(min(q.x, 1.0 - q.x), min(q.y, 1.0 - q.y));
        if (border < 0.012) col = vec3(1.0);
    } else if (eff == 31) {
        // Rainbow Thermal heat-vision camera!
        float heat = clamp(luma(col) * 1.12 + 0.08 * sin(uTime * 2.0 + vUv.y * 6.0), 0.0, 1.0);
        col = thermalPalette(heat);
    } else if (eff == 32) {
        // 8-Bit Pixel: giant chunky retro blocks!
        float cells = mix(46.0, 26.0, clamp((uStrength - 0.7) / 0.7, 0.0, 1.0));
        vec2 grid = vec2(cells * uAspect, cells);
        vec2 puv = (floor(vUv * grid) + 0.5) / grid;
        vec3 pcol = (scanMode == 6) ? sampleCam(uScanTex, puv) : sampleCam(uTex, puv);
        // Quantize to chunky retro 8-bit colors.
        col = floor(pcol * 6.0 + 0.5) / 6.0;
        vec2 f = fract(vUv * grid);
        float pxEdge = step(0.08, f.x) * step(0.08, f.y);
        col *= 0.86 + 0.14 * pxEdge;
    } else if (eff == 33 || eff == 34) {
        // Sobel edge detection for Comic Pop (33) and Neon X-Ray (34).
        vec2 eps = vec2(0.0045 / uAspect, 0.0045);
        float tl = luma(scanMode == 6 ? sampleCam(uScanTex, uv + vec2(-eps.x, eps.y)) : sampleCam(uTex, uv + vec2(-eps.x, eps.y)));
        float tr = luma(scanMode == 6 ? sampleCam(uScanTex, uv + vec2(eps.x, eps.y)) : sampleCam(uTex, uv + vec2(eps.x, eps.y)));
        float bl = luma(scanMode == 6 ? sampleCam(uScanTex, uv + vec2(-eps.x, -eps.y)) : sampleCam(uTex, uv + vec2(-eps.x, -eps.y)));
        float br = luma(scanMode == 6 ? sampleCam(uScanTex, uv + vec2(eps.x, -eps.y)) : sampleCam(uTex, uv + vec2(eps.x, -eps.y)));
        float gx = (tr + br) - (tl + bl);
        float gy = (tl + tr) - (bl + br);
        float edge = clamp(length(vec2(gx, gy)) * 3.8, 0.0, 1.0);
        if (eff == 33) {
            // Comic Pop: bright cel-shaded colors + bold black ink outlines.
            vec3 poster = floor(col * 4.5 + 0.5) / 4.5;
            poster = mix(vec3(luma(poster)), poster, 1.45);
            float dots = sin(vUv.x * 160.0 * uAspect) * sin(vUv.y * 160.0);
            poster *= 0.94 + 0.06 * smoothstep(0.0, 0.5, dots);
            col = mix(clamp(poster, 0.0, 1.0), vec3(0.06, 0.05, 0.1), smoothstep(0.32, 0.58, edge));
        } else {
            // Neon X-Ray: electric glowing neon outlines on dark club background.
            vec3 neon = 0.55 + 0.45 * cos(uTime * 2.2 + vUv.x * 4.0 + vec3(0.0, 2.0, 4.2));
            col = col * 0.14 + neon * smoothstep(0.14, 0.62, edge) * 1.35;
        }
    }

    // Subtle shimmering mirror seam on Double Mirror.
    if (eff == 6) {
        float seam = exp(-abs(vUv.x - 0.5) * 260.0);
        col = mix(col, vec3(0.85, 0.96, 1.0), seam * 0.55);
    }

    // Add glowing cyan Time-Warp laser line on top.
    if (laserGlow > 0.001) {
        vec3 beam = mix(vec3(0.15, 0.92, 1.0), vec3(1.0, 1.0, 1.0), clamp(laserGlow * 0.85, 0.0, 1.0));
        col = mix(col, beam, clamp(laserGlow, 0.0, 1.0));
    }

    // Gentle studio vignette so HUD badges always read crisply.
    float vig = 1.0 - 0.22 * dot((vUv - 0.5) * 1.35, (vUv - 0.5) * 1.35);
    col *= clamp(vig, 0.75, 1.0);

    // Polaroid frame glow when manually frozen!
    if (scanMode == 6) {
        float bx = min(vUv.x, 1.0 - vUv.x);
        float by = min(vUv.y, 1.0 - vUv.y);
        if (bx < 0.018 || by < 0.025) col = mix(col, vec3(0.98, 0.97, 0.94), 0.92);
    }

    // Camera shutter flash!
    if (uFlash > 0.001) {
        col = mix(col, vec3(1.0), clamp(uFlash, 0.0, 1.0));
    }

    fragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
}
