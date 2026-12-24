#version 100
// The whole picture: paint below, the land's ink above.
attribute vec2 a_at;
uniform mat4 u_ink;
uniform vec4 u_fit;                     // window -> paint: 2 x 2
uniform vec2 u_fitAt;
varying vec2 v_paint, v_ink;
void main() {
    v_paint = u_fitAt + vec2(dot(u_fit.xy, a_at), dot(u_fit.zw, a_at));
    v_ink = (u_ink * vec4(a_at, 0., 1.)).xy;
    gl_Position = vec4(a_at * 2. - 1., 0., 1.);
}
