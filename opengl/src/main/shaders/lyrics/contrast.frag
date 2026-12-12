#include "fragment.glsl"

uniform sampler2D mask;
uniform sampler2D scene;
uniform vec2 screen;
float luma(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }
void main() {
    vec2 uv = gl_FragCoord.xy / screen;
    vec4 m = DM_SAMPLE(mask, uv);
    if (m.a < 0.003) discard;
    vec3 c = clamp(m.rgb / m.a, 0.0, 1.0);
    vec3 bg = DM_SAMPLE(scene, uv).rgb;
    float lc = luma(c);
    float backgroundLuma = luma(bg);
    float difference = abs(lc - backgroundLuma);
    // Saturated scenery can still be close to the text in luminance.
    float chromaDifference = length(c - bg) * 0.25;
    float sim = 1.0 - smoothstep(0.13, 0.42, max(chromaDifference, difference));
    // 阴影、描边（很暗）不动
    sim *= smoothstep(0.08, 0.16, lc);
    vec3 target = backgroundLuma > 0.45 ? c * 0.15 : mix(c, vec3(1.0), 0.86);
    vec3 outc = mix(c, target, sim);
    DM_COLOR = vec4(outc * m.a, m.a);
}
