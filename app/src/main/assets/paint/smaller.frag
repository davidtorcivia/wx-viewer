#version 300 es
// The next coarser copy of a scan: the mean, and beside it the strongest, so that a small cell of very heavy rain is not lost from afar.
precision highp float;
precision highp sampler2D;
uniform sampler2D u_scan;
uniform int u_from;
out vec4 o;
void main() {
    ivec2 i = ivec2(gl_FragCoord.xy) * 2, m = textureSize(u_scan, u_from) - 1;
    vec4 a = texelFetch(u_scan, min(i, m), u_from), b = texelFetch(u_scan, min(i + ivec2(1, 0), m), u_from);
    vec4 c = texelFetch(u_scan, min(i + ivec2(0, 1), m), u_from), d = texelFetch(u_scan, min(i + ivec2(1, 1), m), u_from);
    o = vec4((a.rgb + b.rgb + c.rgb + d.rgb) * .25, max(max(a.a, b.a), max(c.a, d.a)));
}
