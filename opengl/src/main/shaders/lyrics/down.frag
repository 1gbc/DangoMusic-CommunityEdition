#include "fragment.glsl"

DM_IN vec2 uv;
uniform sampler2D tex;
uniform vec2 texel;
uniform sampler2D glyphDepth;
uniform bool recordDepth;

// Sample colour and depth at the same pixel centre. An unlit pixel must not lend its
// (possibly much nearer) scene depth to the halo. Reverse depth retains FP16 precision.
vec4 glowSource(vec2 p) {
    vec3 c = DM_SAMPLE(tex, p).rgb;
    float z = DM_SAMPLE(glyphDepth, p).r;
    return vec4(c, (c.r + c.g + c.b) * (1.0 - z) * 128.0);
}

void main() {
    if (recordDepth) {
        // Exactly two source pixels per axis, even for odd or non-power-of-two viewports.
        vec2 p = (2.0 * gl_FragCoord.xy - 0.5) * texel;
        DM_COLOR = (glowSource(p) + glowSource(p + vec2(texel.x, 0.0))
                  + glowSource(p + vec2(0.0, texel.y)) + glowSource(p + texel)) * 0.25;
        return;
    }
    vec4 c = DM_SAMPLE(tex, uv) * 4.0;
    c += DM_SAMPLE(tex, uv - texel);
    c += DM_SAMPLE(tex, uv + texel);
    c += DM_SAMPLE(tex, uv + vec2(texel.x, -texel.y));
    c += DM_SAMPLE(tex, uv + vec2(-texel.x, texel.y));
    DM_COLOR = c / 8.0;
}
