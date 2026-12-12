#include "vertex.glsl"

DM_OUT vec2 uv;

void main(){
    gl_Position = DM_VERTEX;
    uv = DM_UV;
}
