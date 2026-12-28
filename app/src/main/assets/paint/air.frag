#version 300 es
// Bare paper with the grain it has under the rain, for a layer whose ink is drawn upon it.
precision highp float;
precision highp sampler2D;
uniform sampler2D u_fine;
uniform vec4 u_view, u_turn;            // as in paint.frag
uniform vec2 u_sheet;                   // the net's corner in the paper's own units
uniform float u_mix, u_calm, u_share;   // between two whole zooms; how calm; how much of this layer is there
uniform vec3 u_paper;
out vec4 o;
void main() {
    vec2 s = u_view.yz + vec2(gl_FragCoord.x, -gl_FragCoord.y) * u_view.x;
    vec2 q = u_sheet + u_turn.zw + vec2(s.x * u_turn.x - s.y * u_turn.y, s.x * u_turn.y + s.y * u_turn.x);
    vec4 n = (mix(texture(u_fine, q / 256.), texture(u_fine, q / 128.), u_mix) - .5) / sqrt(u_mix * u_mix + (1. - u_mix) * (1. - u_mix));
    o = vec4(u_paper * (1. + n.a * .64 * (1. - .62 * u_calm) * .05 + n.g * .02), u_share);
}
