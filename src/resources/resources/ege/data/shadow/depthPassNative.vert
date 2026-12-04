#version 450

// Native twin of depthPass.vert (the facade's depth program, kept for the casters that still draw through the facade).
// The light matrix and the transformation are the push constants: 2 * 64 = 128 bytes, the limit Vulkan guarantees.
// The product keeps the order of the legacy shader (the light matrix first), so the same arithmetic gives the same bits.
// in_lightSpaceMatrix is the matrix of the light as the receivers and the facade's casters have it, depth in [-1, 1]. The
// render API draws in [0, 1]: the depth is converted here, after the product, (z + w) / 2. With w = 1 (an orthographic light)
// that is what the facade's viewport transform computes, z * 0.5 + 0.5, so a vertex gets the facade's depth to the bit; a
// matrix converted on the CPU (ClipSpace.zeroToOne) rounds otherwise and moved shaded pixels (gale/doc/RENDER_R4.md 8.7).
// Only a vertex that a clip of the light's volume creates may still land one level of the 24 bits apart.
layout(push_constant, std430) uniform Push {
	mat4 in_lightSpaceMatrix;
	mat4 in_matrixTransformation;
};

layout(location = 0) in vec3 in_position;

void main() {
	vec4 position = in_lightSpaceMatrix * in_matrixTransformation * vec4(in_position, 1.0);
	position.z = (position.z + position.w) * 0.5;
	gl_Position = position;
}
