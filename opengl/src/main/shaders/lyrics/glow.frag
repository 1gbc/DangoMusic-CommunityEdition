#include "fragment.glsl"

DM_IN vec2 uv;
uniform sampler2D tex;
uniform vec3 tint;
uniform float exposure;
uniform float preserveCoverage;
uniform bool clipHalo;
float rand(vec2 co) { return fract(sin(dot(co, vec2(12.9898, 78.233))) * 43758.5453); }
void main() {
    vec4 g = DM_SAMPLE(tex, uv);
    gl_FragDepth = gl_FragCoord.z;
    if (clipHalo) {
        // All blur passes are linear, so alpha / RGB energy recovers the contributing
        // glyphs' depth here. Test again to keep light from spilling onto foreground faces.
        float light = g.r + g.g + g.b;
        if (light <= 0.0) discard;
        gl_FragDepth = clamp(1.0 - g.a / (128.0 * light), 0.0, 1.0);
    }
    vec3 energy = g.rgb * tint * exposure;
    vec3 c = vec3(1.0) - exp(-energy);
    // 按概率进位到 1/255 的整数倍：光晕最外圈以细颗粒慢慢淡出，不会在暗处露出一条边
    c = floor(c * 255.0 + rand(gl_FragCoord.xy)) / 255.0;
    DM_COLOR = vec4(c, preserveCoverage > 0.5 ? max(c.r, max(c.g, c.b)) : 1.0);
}
