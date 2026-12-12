#include "fragment.glsl"

uniform sampler2D mask;
uniform sampler2D d0;
uniform sampler2D d1;
uniform sampler2D halo;
uniform sampler2D sharp;
uniform sampler2D soft;
uniform vec2 screen;
uniform vec2 t0;
uniform vec2 t1;
uniform float opacity;
uniform float refraction;
uniform float emission;
uniform float haloAmt;
uniform float frost;
uniform float solid;
uniform float tintText;
uniform float brightness;
uniform float contrast;
uniform float premul;
// Offscreen targets need coverage for the halo as well as the text and shadow.
float coverage(float alpha, vec3 glow) {
    return premul > 0.5 ? alpha + (1.0 - alpha) * max(glow.r, max(glow.g, glow.b)) : alpha;
}
float rand(vec2 co) { return fract(sin(dot(co, vec2(12.9898, 78.233))) * 43758.5453); }
float luma(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }
// 字和后面的画面颜色太接近时，往相反的明暗方向推：背景亮就把字压暗，背景暗就把字提亮（保留字的色相）
vec3 separate(vec3 col, vec3 bg) {
    float d = max(length(col - bg) * 0.7, abs(luma(col) - luma(bg)) * 1.6);
    float sim = 1.0 - smoothstep(0.18, 0.42, d);
    vec3 target = luma(bg) > 0.45 ? col * 0.22 : mix(col, vec3(1.0), 0.75);
    return mix(col, target, sim);
}
void main() {
    vec2 uv = gl_FragCoord.xy / screen;
    vec4 m = DM_SAMPLE(mask, uv);
    float cov = m.a;
    vec3 behind = DM_SAMPLE(soft, uv).rgb;
    float shadowMask = DM_SAMPLE(d0, uv + vec2(-0.75, 1.0) / screen).a;
    float shadow = shadowMask * opacity * mix(0.10, 0.54, smoothstep(0.22, 0.68, luma(behind)));
    vec3 energy = DM_SAMPLE(halo, uv).rgb * haloAmt;
    if (cov < 0.003 && shadow < 0.003 && energy.r + energy.g + energy.b < 0.003) discard;
    vec3 g = vec3(1.0) - exp(-energy);
    g = floor(g * 255.0 + rand(gl_FragCoord.xy)) / 255.0;
    if (cov < 0.003) {
        DM_COLOR = vec4(g * (1.0 - shadow), coverage(shadow, g));
        return;
    }

    float hx = (DM_SAMPLE(d0, uv + vec2(t0.x, 0.0)).a - DM_SAMPLE(d0, uv - vec2(t0.x, 0.0)).a) * 0.6
             + (DM_SAMPLE(d1, uv + vec2(t1.x, 0.0)).a - DM_SAMPLE(d1, uv - vec2(t1.x, 0.0)).a) * 0.4;
    float hy = (DM_SAMPLE(d0, uv + vec2(0.0, t0.y)).a - DM_SAMPLE(d0, uv - vec2(0.0, t0.y)).a) * 0.6
             + (DM_SAMPLE(d1, uv + vec2(0.0, t1.y)).a - DM_SAMPLE(d1, uv - vec2(0.0, t1.y)).a) * 0.4;
    vec3 n = normalize(vec3(-hx * 2.4, -hy * 2.4, 1.0));
    vec3 c = clamp(m.rgb / max(cov, 0.02), 0.0, 1.0);
    float lit = max(c.r, max(c.g, c.b));
    vec3 hue = c / max(lit, 0.001);

    vec2 off = -n.xy * refraction / screen;
    vec3 sharpC = vec3(DM_SAMPLE(sharp, uv + off * 1.25).r, DM_SAMPLE(sharp, uv + off).g, DM_SAMPLE(sharp, uv + off * 0.75).b);
    vec3 bg = mix(sharpC, DM_SAMPLE(soft, uv + off).rgb, frost);
    float fres = pow(1.0 - n.z, 1.3);
    float spec = pow(max(dot(n, normalize(vec3(-0.5, 0.55, 0.68))), 0.0), 22.0);
    vec3 rim = mix(vec3(1.0), hue, 0.35) * (fres * 1.1 + spec * 0.7) * (0.45 + 0.55 * lit);
    vec3 inner = hue * emission * (0.2 + 0.8 * lit);
    vec3 lightC = (inner + rim) * brightness;
    float bgDim = 0.78;
    if (contrast > 0.5) {
        lightC = separate(lightC + bg * 0.3, behind) - bg * 0.3;
        bgDim = mix(0.78, 0.5, smoothstep(0.55, 0.85, luma(behind)));
    }
    vec3 glassC = bg * bgDim + max(lightC, vec3(0.0));
    vec3 solidC = mix(vec3(1.0), hue, tintText) * (0.35 + 0.65 * lit) * brightness + inner * 0.4;
    vec3 body = mix(glassC, solidC, solid);
    if (contrast > 0.5 && solid > 0.5) body = separate(body, behind);
    float a = cov * opacity;
    float combined = a + shadow * (1.0 - a);
    DM_COLOR = vec4(body * a + g * (1.0 - combined), coverage(combined, g));
}
