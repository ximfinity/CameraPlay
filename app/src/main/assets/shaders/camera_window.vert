#version 300 es
// The camera window: a quad over uRect (x0, y0, x1, y1 in world units), with room for the border.
uniform vec4 uRect;
uniform float uAspect;
uniform float uBorder;
out vec2 vLocal; // world units relative to the window's centre

void main() {
    vec2 c = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
    vec2 lo = uRect.xy - uBorder;
    vec2 hi = uRect.zw + uBorder;
    vec2 world = mix(lo, hi, c);
    vLocal = world - (uRect.xy + uRect.zw) * 0.5;
    gl_Position = vec4(vec2(world.x / uAspect, world.y) * 2.0 - 1.0, 0.0, 1.0);
}
