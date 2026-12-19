#version 300 es
precision highp float;
// The live camera picture in a rounded frame whose colour says how well the player is placed.
in vec2 vLocal;
out vec4 fragColor;
uniform vec4 uRect;
uniform float uBorder;
uniform vec4 uBorderColor;
uniform float uHasImage;
uniform float uAlpha;
uniform sampler2D uTex; // RGBA, rows top to bottom

float sdRound(vec2 p, vec2 b, float r) {
    vec2 q = abs(p) - b + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

void main() {
    vec2 half_ = (uRect.zw - uRect.xy) * 0.5;
    float r = min(half_.x, half_.y) * 0.12;
    float aa = fwidth(vLocal.x) * 1.0;
    float inner = sdRound(vLocal, half_, r);
    float outer = sdRound(vLocal, half_ + uBorder, r + uBorder);
    vec2 uv = vLocal / (half_ * 2.0) + 0.5;
    vec3 img = uHasImage > 0.5 ? texture(uTex, vec2(uv.x, 1.0 - uv.y)).rgb : vec3(0.06, 0.08, 0.14);
    img *= 0.85; // a little darker so the skeleton on top stands out
    float inImage = 1.0 - smoothstep(-aa, aa, inner);
    float inFrame = 1.0 - smoothstep(-aa, aa, outer);
    vec3 col = mix(uBorderColor.rgb, img, inImage);
    float a = inFrame * uAlpha;
    fragColor = vec4(col * a, a);
}
