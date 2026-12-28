// Units of the ground from the middle of the net -> degrees from there, east and south. Written so that no digit is lost over a street.
vec2 degrees_(vec2 u) {
    float d = u.y * u_sky.y, h = d * .5, h2 = h * h, sh = h * (1. + h2 / 6. * (1. + h2 / 20. * (1. + h2 / 42.))), ch = 1. + h2 * .5 * (1. + h2 / 12. * (1. + h2 / 30.));
    float up = 2. * (u_sky.w * ch + u_sky.z * sh) * sh, x = up / (1. + u_sky.z * (u_sky.z + up)), x2 = x * x;
    float a = abs(x) < .4 ? x * (1. - x2 * (1. / 3. - x2 * (.2 - x2 / 7.))) : atan(x);
    return vec2(u.x * u_sky.x, -a * 57.29577951308232);
}
vec4 b3(float f) { float g = 1. - f; return vec4(g * g * g, 3. * f * f * f - 6. * f * f + 4., 3. * g * g * g - 6. * g * g + 4., f * f * f) / 6.; }
