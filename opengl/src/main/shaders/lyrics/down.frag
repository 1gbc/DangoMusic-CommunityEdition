#include "fragment.glsl"

DM_IN vec2 uv;
uniform sampler2D tex;
uniform vec2 texel;
void main() {
    vec4 c = DM_SAMPLE(tex, uv) * 4.0;
    c += DM_SAMPLE(tex, uv - texel);
    c += DM_SAMPLE(tex, uv + texel);
    c += DM_SAMPLE(tex, uv + vec2(texel.x, -texel.y));
    c += DM_SAMPLE(tex, uv + vec2(-texel.x, texel.y));
    DM_COLOR = c / 8.0;
}
