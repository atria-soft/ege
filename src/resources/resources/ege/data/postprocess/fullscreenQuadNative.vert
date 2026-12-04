#version 450

// Native twin of fullscreenQuad.vert (lot R4.3f of gale/doc/RENDER_R4.md): a quad in clip space with its texture coordinates, the
// vertex stage of the debug thumbnails of the shadow maps (and of the full-screen effects, lot R4.3e). The streams are those of a
// mesh: 0 position, 1 texture coordinate.
layout(location = 0) in vec3 in_position;
layout(location = 1) in vec2 in_texCoord;

layout(location = 0) out vec2 v_texCoord;

void main(void) {
	gl_Position = vec4(in_position, 1.0);
	v_texCoord = in_texCoord;
}
