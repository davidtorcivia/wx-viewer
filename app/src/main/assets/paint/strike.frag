#version 300 es
// Red: the rim of ink round a young one. Green: its light. Blue: an old one, the weaker the older. Of all that lie on a dot the strongest counts.
precision highp float;
uniform vec2 u_dot;                     // as in strike.vert
in vec2 v_at;
flat in vec2 v_pen;
out vec4 o;
void main() {
    float far = length(v_at), in_ = clamp((v_pen.x - far) / u_dot.y + .5, 0., 1.);
    o = v_pen.y > 0. ? vec4(0., 0., in_ * v_pen.y, 0.) : vec4(clamp((v_pen.x + 1.1 - far) / u_dot.y + .5, 0., 1.), in_, 0., 0.);
}
