#include "fragment.glsl"

DM_IN vec2 uv;
uniform sampler2D tex;
uniform vec2 texel;
uniform float intensity;
void main() {
    vec4 s = DM_SAMPLE(tex, uv + vec2(-2.0 * texel.x, 0.0));
    s += DM_SAMPLE(tex, uv + vec2(2.0 * texel.x, 0.0));
    s += DM_SAMPLE(tex, uv + vec2(0.0, -2.0 * texel.y));
    s += DM_SAMPLE(tex, uv + vec2(0.0, 2.0 * texel.y));
    s += DM_SAMPLE(tex, uv + vec2(-texel.x, texel.y)) * 2.0;
    s += DM_SAMPLE(tex, uv + vec2(texel.x, texel.y)) * 2.0;
    s += DM_SAMPLE(tex, uv + vec2(texel.x, -texel.y)) * 2.0;
    s += DM_SAMPLE(tex, uv + vec2(-texel.x, -texel.y)) * 2.0;
    DM_COLOR = s / 12.0 * intensity;
}
