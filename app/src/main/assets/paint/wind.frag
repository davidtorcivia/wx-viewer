#version 300 es
// Ink of a stroke: its rim follows the tooth of the paper, and a hair thinner than a dot is paler, not broken.
precision highp float;
precision highp sampler2D;
uniform sampler2D u_fine;
uniform vec4 u_view;                    // as in paint.frag
uniform vec4 u_ink;                     // the ink and how strong it is
uniform vec4 u_ring;                    // paper kept bare for the ring of the place: middle and half size, dp; far away when there is none
in vec3 v_pen;
in vec2 v_glass, v_sheet;
out vec4 o;
void main() {
    float n = texture(u_fine, v_sheet / 128.).b - .5;
    float ink = clamp((v_pen.y + n * .22 - abs(v_pen.x)) / u_view.x + .5, 0., 1.) * min(1., v_pen.y * 2.6 / u_view.x) * min(1., v_pen.z * 3.);
    ink *= smoothstep(0., 7., length(v_glass - u_ring.xy) - u_ring.z - 1.);
    o = vec4(u_ink.rgb, clamp(ink * u_ink.a * (1. + n * .35), 0., 1.));
}
