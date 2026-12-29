#version 300 es
// Red: ink. Green: lifted. It thins and pales to its tail and is pressed at its head, for only there the eye sees that it runs. A hair thinner than a dot is paler, not broken.
precision highp float;
uniform vec4 u_view;                    // as in paint.frag
in vec4 v_pen;
out vec2 o;
void main() {
    float u = clamp(v_pen.w, 0., 1.);
    float half_ = v_pen.y * pow(u, 1.15) * sqrt(min(1., (1. - u) / .12)) + .1, ink = pow(u, 1.5) * 1.12;
    float here = u == v_pen.w ? clamp((half_ - abs(v_pen.x)) / u_view.x + .5, 0., 1.) * min(1., half_ * 2. / u_view.x) * ink * abs(v_pen.z) : 0.;
    o = v_pen.z > 0. ? vec2(here, 0.) : vec2(0., here);
}
