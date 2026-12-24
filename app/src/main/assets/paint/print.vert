#version 100
// The whole picture: paint below, the land's ink above.
attribute vec2 a_at;
uniform mat4 u_ink;
uniform vec4 u_fit;                     // window -> paint: 2 x 2
uniform vec2 u_fitAt;
uniform vec4 u_ground;                  // window -> units of the ground from the middle of the map: 2 x 2
uniform vec4 u_hatchAt, u_hatchOldAt;   // these -> hatched ground: xy + p * zw
varying vec2 v_paint, v_ink, v_ground, v_hatch, v_hatchOld;
void main() {
    v_paint = u_fitAt + vec2(dot(u_fit.xy, a_at), dot(u_fit.zw, a_at));
    v_ink = (u_ink * vec4(a_at, 0., 1.)).xy;
    v_ground = vec2(dot(u_ground.xy, a_at - .5), dot(u_ground.zw, a_at - .5));
    v_hatch = u_hatchAt.xy + v_ground * u_hatchAt.zw;
    v_hatchOld = u_hatchOldAt.xy + v_ground * u_hatchOldAt.zw;
    gl_Position = vec4(a_at * 2. - 1., 0., 1.);
}
