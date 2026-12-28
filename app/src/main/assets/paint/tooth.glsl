// The small unrest of the paper at a place in its own units: fingers of water, fibres, lead, grain. Two sizes of it are mixed by the zoom.
vec4 tooth(vec2 q) { return (mix(texture(u_fine, q / 256.), texture(u_fine, q / 128.), u_mix) - .5) / sqrt(u_mix * u_mix + (1. - u_mix) * (1. - u_mix)); }
