// Where nobody looks, the sheet says so by a thin ruling. That is not the same as dry, or clear. [r]: how many lines lie between here and the corner
// of the paper; [blind]: how sure it is that nobody looks; [bare]: how far the paper is kept free.
vec3 ruling(float r, float blind, float bare) {
    float far = abs(fract(r) - .5), between = abs(fract(r + .5) - .5), dp = 8. * .7071 * u_view.w;
    float ruled = max((1. - smoothstep(.25, .75, (.5 - far) * dp)), (1. - smoothstep(.25, .75, (.5 - between) * dp)) * u_mix);
    return exp(-blind * (.05 + .22 * ruled * (1. - bare)) * u_noRadarInk);
}
