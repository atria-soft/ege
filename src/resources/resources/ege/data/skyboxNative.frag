#version 450

// Native twin of skybox.frag: the cube map is the set 1.
layout(set = 1, binding = 0) uniform samplerCube cubeMap;

layout(location = 0) in vec3 io_textureCoords;

layout(location = 0) out vec4 out_Color;

void main() {
	out_Color = texture(cubeMap, io_textureCoords);
}
