#version 450

// Native twin of wireColor.vert (the coloured grid and lines): the view is the set 0 of gale, the transformation the push
// constant. The attributes are those of the four streams of a mesh: 0 position, 3 colour.
#include "gale:view_scene.glsl"

layout(push_constant, std430) uniform Push {
	mat4 in_matrixTransformation;
};

layout(location = 0) in vec3 in_position;
layout(location = 3) in vec4 in_colors;

layout(location = 0) out vec4 io_color;

void main() {
	gl_Position = in_matrixProjection * in_matrixView * in_matrixTransformation * vec4(in_position, 1.0);
	io_color = in_colors;
}
