#version 100
#extension GL_OES_EGL_image_external : require
precision highp float;
uniform sampler2D u_paint;
uniform samplerExternalOES u_land;
uniform vec3 u_paper;
uniform float u_hasLand, u_glaze;       // how far the ink is a glaze (1: it only darkens, as in print) and not a cover
varying vec2 v_paint, v_ink;
void main() {
    vec4 p = texture2D(u_paint, v_paint), i = texture2D(u_land, v_ink) * u_hasLand;
    vec2 e = abs(v_paint - .5);
    if (max(e.x, e.y) > .5) p = vec4(u_paper, 1.);
    i *= p.a;
    // Ink with a lot of light in it covers, dark ink glazes: a white halo stays white, and black stays black.
    vec3 through = p.rgb * (i.rgb + 1. - i.a), over = i.rgb + p.rgb * (1. - i.a);
    gl_FragColor = vec4(mix(over, through, u_glaze), 1.);
}
