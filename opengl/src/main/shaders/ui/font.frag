#include "fragment.glsl"

uniform sampler2D u_Font;
uniform vec4 u_Color;
uniform float u_Opacity;

DM_IN vec2 uv;

void main() {
    float alpha = DM_SAMPLE(u_Font, uv).r;
    DM_COLOR = vec4(u_Color.rgb, u_Color.a * alpha * u_Opacity);
}
