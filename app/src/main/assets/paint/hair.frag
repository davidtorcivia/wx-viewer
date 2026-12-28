#version 300 es
// Red: ink. Green: lifted. A hair thinner than a dot is paler, not broken.
precision highp float;
uniform vec4 u_view;                    // as in paint.frag
in vec3 v_pen;
out vec2 o;
void main() {
    float here = clamp((v_pen.y - abs(v_pen.x)) / u_view.x + .5, 0., 1.) * min(1., v_pen.y * 2. / u_view.x) * abs(v_pen.z);
    o = v_pen.z > 0. ? vec2(here, 0.) : vec2(0., here);
}
