#include "fragment.glsl"

uniform sampler2D u_Texture;

DM_IN vec2 uv;

void main(){
    DM_COLOR = DM_SAMPLE(u_Texture, uv);
}
