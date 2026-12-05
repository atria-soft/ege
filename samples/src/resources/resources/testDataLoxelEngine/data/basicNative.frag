#version 450

// The texture of the mesh, as it is (the twin of the legacy basic.frag this file replaced): the texture is the set 1 of the
// component.
layout(location = 0) in vec2 io_textureCoords;

layout(set = 1, binding = 0) uniform sampler2D in_textureBase;

layout(location = 0) out vec4 out_Color;

void main(void) {
	out_Color = texture(in_textureBase, io_textureCoords);
}
