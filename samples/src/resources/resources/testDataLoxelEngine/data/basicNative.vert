#version 450

// A mesh with its texture, native program of the render API (the twin of the legacy basic.vert this file replaced, the same
// arithmetic): the view in the set 0 of gale (gale:view_scene.glsl, written by ege once per view), the transformation of the
// entity pushed. The attributes are those of the streams of a mesh: 0 position, 1 texture coordinates.
#include "gale:view_scene.glsl"

layout(push_constant, std430) uniform Push {
	mat4 in_matrixTransformation;
};

layout(location = 0) in vec3 in_position;
layout(location = 1) in vec2 in_textureCoords;

layout(location = 0) out vec2 io_textureCoords;

void main(void) {
	gl_Position = in_matrixProjection * in_matrixView * in_matrixTransformation * vec4(in_position, 1.0);
	io_textureCoords = in_textureCoords;
}
