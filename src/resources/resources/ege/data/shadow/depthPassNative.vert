#version 450

// Native twin of depthPass.vert (the facade's depth program, kept for the casters that still draw through the facade).
// The light matrix and the transformation are the push constants: 2 * 64 = 128 bytes, the limit Vulkan guarantees.
// The product keeps the order of the legacy shader (the light matrix first), so the same arithmetic gives the same bits.
// in_lightSpaceMatrix is the matrix of the light with a depth in [0, 1] (ClipSpace.zeroToOne): the render API draws in it.
layout(push_constant, std430) uniform Push {
	mat4 in_lightSpaceMatrix;
	mat4 in_matrixTransformation;
};

layout(location = 0) in vec3 in_position;

void main() {
	gl_Position = in_lightSpaceMatrix * in_matrixTransformation * vec4(in_position, 1.0);
}
