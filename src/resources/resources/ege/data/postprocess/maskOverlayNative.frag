#version 450

// Native twin of maskOverlay.frag (lot R4.3e of gale/doc/RENDER_R4.md): the colour of the overlay where the silhouette of the
// entity is, nothing elsewhere. The silhouette is the set 1 (sampled without filtering, clamped), the colour the Draw block of
// set 2; the blend (alpha for a tint, additive for a glow) is the pipeline's. discard is terminateInvocation (the shader build
// takes no discard: glslc turns it into a demote that spirv-cross cannot write back as GLSL).
#extension GL_EXT_terminate_invocation : require

layout(set = 1, binding = 0) uniform sampler2D in_silhouetteTexture;
layout(set = 2, binding = 0, std140) uniform Draw {
	vec4 in_overlayColor;
};

layout(location = 0) in vec2 v_texCoord;
layout(location = 0) out vec4 out_Color;

void main(void) {
	float mask = texture(in_silhouetteTexture, v_texCoord).r;
	if (mask <= 0.0) {
		terminateInvocation; // outside the mesh silhouette
	}
	out_Color = in_overlayColor;
}
