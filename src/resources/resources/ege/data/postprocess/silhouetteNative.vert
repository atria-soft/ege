#version 450

// Native twin of silhouette.vert (lot R4.3e of gale/doc/RENDER_R4.md): the same product (projection, view, transformation). The
// projection (depth in [0, 1], ClipSpace.zeroToOne) and the view are the Draw block of set 2, the transformation of the entity the
// push constants (64 bytes): the three matrices together would be 192, above the 128 Vulkan guarantees.
layout(set = 2, binding = 0, std140) uniform Draw {
	mat4 in_matrixProjection;
	mat4 in_matrixView;
};
layout(push_constant, std430) uniform Push {
	mat4 in_matrixTransformation;
};

layout(location = 0) in vec3 in_position;

void main(void) {
	gl_Position = in_matrixProjection * in_matrixView * in_matrixTransformation * vec4(in_position, 1.0);
}
