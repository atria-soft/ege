#version 400 core

#ifdef GL_ES
precision mediump float;
precision mediump int;
#endif

// The lines of a wireframe drawn through the render API into the pass of the view (scene-check, scene debug).
layout (location = 0) in vec3 in_position;
uniform mat4 in_matrixTransformation;
uniform mat4 in_matrixProjection;
uniform mat4 in_matrixView;

void main(void) {
	gl_Position = in_matrixProjection * in_matrixView * in_matrixTransformation * vec4(in_position, 1.0);
}
