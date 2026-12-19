#version 300 es
precision mediump float;
in vec2 vUv;
out vec4 fragColor;
uniform sampler2D uTex;  // premultiplied RGBA art
uniform vec4 uColor;     // tint (rgb) and fade (a)
uniform float uFlash;    // 0..1 mix toward white, for hits and pickups

void main() {
    vec4 t = texture(uTex, vUv);
    vec3 rgb = mix(t.rgb * uColor.rgb, vec3(t.a), uFlash);
    fragColor = vec4(rgb, t.a) * uColor.a;
}
