#version 150
in vec2 a_Pos;
in vec2 a_UV;
#define DM_OUT out
#define DM_VERTEX vec4(a_Pos, 0.0, 1.0)
#define DM_UV a_UV
