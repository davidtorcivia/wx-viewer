// What is laid does not end like cut paper: over the last of what is known it runs out, here wet and there dry, and round the ring of the place
// the paper is bare. [end]: dp from there, fingered; [s]: dp from the middle of the map.
float ends(float end, float wet, vec2 s) {
    return smoothstep(-mix(1., 16., wet), mix(1., 24., wet), end) * (1. + (1. - wet) * .5 * exp(-max(end, 0.) / 2.)) * smoothstep(0., 7., length(s - u_ring.xy) - u_ring.z - 1.);
}
