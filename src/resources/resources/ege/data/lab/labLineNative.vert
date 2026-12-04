#version 450

// Native twin of labLine.vert, the lines of the lab kit (org.atriasoft.ege.lab.LabRenderer): world positions, one colour per
// vertex, unlit. The projection and the view are the View block of the set 0 of gale.
#include "gale:view_scene.glsl"

layout(location = 0) in vec3 in_position;
layout(location = 3) in vec4 in_colors;

layout(location = 0) out vec4 io_color;

void main() {
	gl_Position = in_matrixProjection * in_matrixView * vec4(in_position, 1.0);
	io_color = in_colors;
}
