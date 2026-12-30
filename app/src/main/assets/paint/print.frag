#version 100
#extension GL_OES_EGL_image_external : require
precision highp float;
uniform sampler2D u_paint;
uniform samplerExternalOES u_land;
uniform vec3 u_paper, u_hatchInk;
uniform vec3 u_bar;                     // dots from the foot at which the land grows faint, those at which it is, and how faint
uniform float u_hasLand, u_glaze;       // how far the ink is a glaze (1: it only darkens, as in print) and not a cover
uniform float u_yields;                 // how far the paint gives way to paper on that ground, so that the lines stay clear on a dark one; not at all in the rain
varying vec2 v_paint, v_ink;

//+ hatching.glsl
void main() {
    vec4 p = texture2D(u_paint, v_paint), i = texture2D(u_land, v_ink) * u_hasLand;
    vec2 e = abs(v_paint - .5);
    if (max(e.x, e.y) > .5) p = vec4(u_paper, 1.);
    // Under the system's clock the land is only a breath, or nobody could read the time; the paint runs on.
    float bar = mix(1., u_bar.z, smoothstep(u_bar.x, u_bar.y, gl_FragCoord.y)), bare = 1. - i.a;
    i *= bar;
    // Yellow is no ink but the rim round a name: white, and the paint gives way to paper under it. Inks with that little blue have more red than green.
    float rim = max(0., min(i.r, i.g) - i.b - 4. * max(0., i.r - i.g));
    i.b = mix(i.b, max(i.b, max(i.r, i.g)), min(1., rim * 8.));
    p.rgb = mix(p.rgb, u_paper, rim * .62);
    // Over the rain, and only where the land has laid nothing: its waters, its roads and the rims of its names keep themselves free.
    if (u_hatched.x > 0.) { float red = hatching() * u_hatched.x * bar * bare; p.rgb = mix(mix(p.rgb, u_paper, under * u_hatched.x * u_yields), u_hatchInk, red); }
    // Ink with a lot of light in it covers, dark ink glazes: a white halo stays white, and black stays black.
    vec3 through = p.rgb * (i.rgb + 1. - i.a), over = i.rgb + p.rgb * (1. - i.a);
    gl_FragColor = vec4(mix(over, through, u_glaze), 1.);
}
