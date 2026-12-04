#version 450

// Native twin of wireCheck.vert (scene-check, scene debug): the same arithmetic, its loose uniforms in the Draw block of set 2,
// the only set WireframeRenderer writes. The projection is the one the render API gets (depth in [0, 1], ClipSpace.zeroToOne).
layout(set = 2, binding = 0, std140) uniform Draw {
	mat4 in_matrixTransformation;
	mat4 in_matrixProjection;
	mat4 in_matrixView;
};

layout(location = 0) in vec3 in_position;

void main() {
	gl_Position = in_matrixProjection * in_matrixView * in_matrixTransformation * vec4(in_position, 1.0);
}
