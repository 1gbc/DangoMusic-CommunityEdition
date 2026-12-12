#include "fragment.glsl"

uniform vec4 u_Bounds;// x y width height
uniform float u_Radius;
uniform vec4 u_FillColor;
uniform vec4 u_FillEndColor;
uniform vec4 u_ClipBounds;
uniform float u_ClipRadius;

uniform float u_BorderWidth;
uniform vec4 u_BorderColor;

uniform vec4 u_ShadowColor;
uniform float u_ShadowSize;
uniform vec2 u_ShadowOffset;
// 1 = 光晕只画在形状外面
uniform float u_ShadowOutside;

uniform float u_Opacity;

DM_IN vec2 v_Position;

#include "corners.glsl"

void main() {
    vec2 local = v_Position - u_Bounds.xy;
    vec2 center = u_Bounds.zw * 0.5;

    float fillDist = sdRoundBox(local - center, center, u_Radius);
    float aa = fwidth(fillDist);
    float fillAlpha = 1.0 - smoothstep(-aa, 0.0, fillDist);

    vec4 fillColor = mix(u_FillColor, u_FillEndColor, clamp(local.x / max(u_Bounds.z, 0.001), 0.0, 1.0));
    vec4 shapeColor = fillColor * fillAlpha;
    // 形状（含边框）外缘的距离：光晕只画外面时用
    float shapeDist = fillDist;

    float hasRadius = step(0.1, u_Radius);
    if (u_BorderWidth > 0.0) {
        float expandedDist = fillDist - u_BorderWidth;
        float rectOuterDist = sdRoundBox(local - center, center + vec2(u_BorderWidth), 0.0);
        float outerDist = mix(rectOuterDist, expandedDist, hasRadius);

        shapeDist = outerDist;
        float outerAlpha = 1.0 - smoothstep(-aa, 0.0, outerDist);
        vec4 rawColor = mix(u_BorderColor, fillColor, fillAlpha);
        shapeColor = rawColor * outerAlpha;
    }

    vec4 shadowColor = vec4(0.0);
    if (u_ShadowSize > 0.0) {
        vec2 shadowLocal = local - vec2(u_ShadowOffset.x, -u_ShadowOffset.y);

        float shadowDistRound = sdRoundBox(shadowLocal - center, center, u_Radius) - u_BorderWidth;
        float shadowDistRect = sdRoundBox(shadowLocal - center, center + vec2(u_BorderWidth), 0.0);
        float shadowDist = mix(shadowDistRect, shadowDistRound, hasRadius);

        float shadowMask = 1.0 - smoothstep(0.0, u_ShadowSize, shadowDist);
        shadowMask *= mix(1.0, smoothstep(-aa, 0.0, shapeDist), u_ShadowOutside);
        float shadowAlpha = shadowMask * u_ShadowColor.a;
        shadowColor = vec4(u_ShadowColor.rgb * shadowAlpha, shadowAlpha);
    }

    vec4 color = shapeColor + shadowColor * (1.0 - shapeColor.a);
    if (u_ClipBounds.z > 0.0) {
        vec2 clipHalf = u_ClipBounds.zw * 0.5;
        float clipDist = sdRoundBox(v_Position - u_ClipBounds.xy - clipHalf, clipHalf, u_ClipRadius);
        color.a *= 1.0 - smoothstep(-max(fwidth(clipDist), 0.001), 0.0, clipDist);
    }
    DM_COLOR = vec4(color.rgb, color.a * u_Opacity);
}
