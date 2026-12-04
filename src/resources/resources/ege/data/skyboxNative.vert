#version 450

// Native twin of skybox.vert (lot R4.3d of gale/doc/RENDER_R4.md): the same arithmetic, the values of the view in the Draw
// block of set 2 (the rotation of the sky is multiplied into the view on the CPU, as before: not the set 0, the sky gets no
// shadow). The projection is the one the render API gets (depth in [0, 1], ClipSpace.zeroToOne): xyww puts the sky on the
// far plane (window depth 1) in both conventions, so the depth buffer holds what the facade's draw left there.
layout(set = 2, binding = 0, std140) uniform Draw {
	mat4 in_matrixProjection;
	mat4 in_matrixView;
};

layout(location = 0) in vec3 in_position;

layout(location = 0) out vec3 io_textureCoords;

void main() {
	io_textureCoords = in_position;
	// Strip translation from view matrix (skybox stays at infinity)
	// and write depth = 1.0 via the xyww trick so all geometry renders in front
	vec4 pos = in_matrixProjection * mat4(mat3(in_matrixView)) * vec4(in_position, 1.0);
	gl_Position = pos.xyww;
}
