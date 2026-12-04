#version 450

// Native twin of simple3D.vert: a mesh in one translucent colour. The colour is a push constant, as the legacy uniform
// (nothing sets it in ege: black).
#include "gale:view_scene.glsl"

layout(push_constant, std430) uniform Push {
	mat4 in_matrixTransformation;
	vec4 in_colors;
};

layout(location = 0) in vec3 in_position;

layout(location = 0) out vec4 io_color;

void main() {
	gl_Position = in_matrixProjection * in_matrixView * in_matrixTransformation * vec4(in_position, 1.0);
	io_color = vec4(in_colors.xyz, 0.3);
}
