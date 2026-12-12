#include "fragment.glsl"

DM_IN vec2 uv;
uniform sampler2D tex;
uniform vec3 tint;
uniform float exposure;
uniform float preserveCoverage;
float rand(vec2 co) { return fract(sin(dot(co, vec2(12.9898, 78.233))) * 43758.5453); }
void main() {
    vec4 g = DM_SAMPLE(tex, uv);
    vec3 energy = g.rgb * tint * exposure;
    vec3 c = vec3(1.0) - exp(-energy);
    // 按概率进位到 1/255 的整数倍：光晕最外圈以细颗粒慢慢淡出，不会在暗处露出一条边
    c = floor(c * 255.0 + rand(gl_FragCoord.xy)) / 255.0;
    DM_COLOR = vec4(c, preserveCoverage > 0.5 ? max(c.r, max(c.g, c.b)) : 1.0);
}
