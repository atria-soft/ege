#version 450

// Native twin of debugDepth.frag (lot R4.3f of gale/doc/RENDER_R4.md): the depth of a shadow map as grey levels. The map is read
// by a sampler that does not compare (LINEAR_CLAMP on OpenGL, or when the device filters the depth format linearly, else
// NEAREST_CLAMP; see DepthThumbnailDrawer.sampler) instead of the texture's comparing parameters switched off for the draw;
// the arithmetic is the legacy one.
layout(set = 1, binding = 0) uniform sampler2D in_depthTexture;

layout(location = 0) in vec2 v_texCoord;

layout(location = 0) out vec4 out_Color;

void main(void) {
	float depth = texture(in_depthTexture, v_texCoord).r;
	// Ortho projection has linear depth.
	// Border color is 1.0 (white = no shadow), objects are darker.
	// Apply contrast enhancement: remap depth to make objects more visible.
	// Most depth values cluster near 1.0 in large ortho projections.
	// pow(depth, 8) pushes mid-range values darker while keeping 1.0 white.
	float enhanced = pow(depth, 8.0);
	out_Color = vec4(enhanced, enhanced, enhanced, 1.0);
}
