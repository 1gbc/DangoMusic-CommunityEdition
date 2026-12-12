#include "vertex.glsl"

uniform vec2 u_ScreenSize;
uniform mat4 u_Transform;

DM_OUT vec2 uv;

void main() {
    vec4 vert = u_Transform * vec4(DM_VERTEX.xy, 0.0, 1.0);
    vec2 pos = vert.xy / u_ScreenSize * 2.0 - 1.0;
    gl_Position = vec4(pos.x, -pos.y, vert.z, 1.0);
    uv = DM_UV;
}
