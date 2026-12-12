#include "fragment.glsl"
uniform sampler2D u_Texture;
uniform float u_Opacity;
uniform vec4 u_Bounds;
uniform float u_Radius;
uniform float u_FlowPhase;
uniform float u_CaptionShade;
uniform vec4 u_Occluders[12];
uniform int u_OccluderCount;
uniform float u_OccluderRadiusRatio;
uniform float u_Brightness;
uniform float u_Placeholder;
uniform float u_HorizontalBlur;
DM_IN vec2 uv;
DM_IN vec2 v_Position;

#include "corners.glsl"
void main() {
    vec2 sampleUv = uv;
    if (u_FlowPhase >= 0.0) {
        float phase = u_FlowPhase;
        vec2 drift = vec2(
            sin(uv.y * 6.8 + phase) * 0.21 + cos(uv.x * 4.6 - 2.0 * phase) * 0.07,
            cos(uv.x * 6.0 - phase) * 0.20 + sin(uv.y * 5.2 + 2.0 * phase) * 0.07
        );
        sampleUv = uv * 0.90 + vec2(0.05) + drift;
        // Mirror the edges so drifting colours never expose a fixed strip.
        sampleUv = vec2(1.0) - abs(vec2(1.0) - mod(sampleUv, 2.0));
    }
    vec4 color;
    if (u_Placeholder > 0.5) {
        color = vec4(0.16, 0.16, 0.18, 1.0);
    } else {
        color = DM_SAMPLE(u_Texture, sampleUv);
    }
    // Filter the artwork in its direction of travel. The silhouette and overlap masks stay sharp.
    if (u_Placeholder < 0.5 && u_HorizontalBlur > 0.001) {
        vec2 offset = vec2(u_HorizontalBlur, 0.0);
        vec2 left = vec2(max(0.0, sampleUv.x - offset.x), sampleUv.y);
        vec2 right = vec2(min(1.0, sampleUv.x + offset.x), sampleUv.y);
        color = color * 0.58 + (DM_SAMPLE(u_Texture, left) + DM_SAMPLE(u_Texture, right)) * 0.21;
    }
    color.rgb *= u_Brightness;
    if (u_CaptionShade > 0.0) {
        float height = (v_Position.y - u_Bounds.y) / max(1.0, u_Bounds.w);
        color.rgb *= 1.0 - u_CaptionShade * smoothstep(0.52, 0.98, height);
    }
    if (u_FlowPhase >= 0.0) {
        // Subtle screen-space dithering removes visible steps in dark gradients.
        float noise = fract(52.9829189 * fract(dot(floor(gl_FragCoord.xy), vec2(0.06711056, 0.00583715))));
        color.rgb = clamp(color.rgb * 0.68 + (noise - 0.5) / 255.0, 0.0, 1.0);
    }
    float mask = 1.0;
    if (u_Radius > 0.0) {
        vec2 halfSize = u_Bounds.zw * 0.5;
        float d = sdRoundBox(v_Position - u_Bounds.xy - halfSize, halfSize, u_Radius);
        float aa = max(fwidth(d), 0.0001);
        mask = 1.0 - smoothstep(-aa, 0.0, d);
    }
    for (int i = 0; i < 12; i++) {
        if (i >= u_OccluderCount) break;
        vec4 box = u_Occluders[i];
        float d = sdRoundBox(v_Position - box.xy - box.zw * 0.5, box.zw * 0.5,
            box.z * u_OccluderRadiusRatio);
        mask *= smoothstep(-max(fwidth(d), 0.0001), 0.0, d);
    }
    DM_COLOR = vec4(color.rgb, color.a * mask * u_Opacity);
}
