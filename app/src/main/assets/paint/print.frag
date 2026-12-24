#version 100
#extension GL_OES_EGL_image_external : require
precision highp float;
uniform sampler2D u_paint;
uniform samplerExternalOES u_land;
uniform vec3 u_paper;
uniform vec3 u_bar;                     // dots from the foot at which the land grows faint, those at which it is, and how faint
uniform float u_hasLand, u_glaze;       // how far the ink is a glaze (1: it only darkens, as in print) and not a cover
varying vec2 v_paint, v_ink;
void main() {
    vec4 p = texture2D(u_paint, v_paint), i = texture2D(u_land, v_ink) * u_hasLand;
    vec2 e = abs(v_paint - .5);
    if (max(e.x, e.y) > .5) p = vec4(u_paper, 1.);
    // Under the system's clock the land is only a breath, or nobody could read the time; the paint runs on.
    i *= mix(1., u_bar.z, smoothstep(u_bar.x, u_bar.y, gl_FragCoord.y));
    // Yellow is no ink but the rim round a name: white, and the paint gives way to paper under it. Inks with that little blue have more red than green.
    float rim = max(0., min(i.r, i.g) - i.b - 4. * max(0., i.r - i.g));
    i.b = mix(i.b, max(i.b, max(i.r, i.g)), min(1., rim * 8.));
    p.rgb = mix(p.rgb, u_paper, rim * .62);
    // Ink with a lot of light in it covers, dark ink glazes: a white halo stays white, and black stays black.
    vec3 through = p.rgb * (i.rgb + 1. - i.a), over = i.rgb + p.rgb * (1. - i.a);
    gl_FragColor = vec4(mix(over, through, u_glaze), 1.);
}
