#version 450

// Native twin of outline.frag (lot R4.3e of gale/doc/RENDER_R4.md): the same search of a filled neighbour in a circle of pixels,
// the same arithmetic. The silhouette is the set 1, the values of the draw the Draw block of set 2.
#extension GL_EXT_terminate_invocation : require

layout(set = 1, binding = 0) uniform sampler2D in_silhouetteTexture;
layout(set = 2, binding = 0, std140) uniform Draw {
	vec4 in_outlineColor;
	vec2 in_texelSize;
	float in_outlineSize;
};

layout(location = 0) in vec2 v_texCoord;
layout(location = 0) out vec4 out_Color;

void main(void) {
	// Check if current pixel is inside the silhouette
	float center = texture(in_silhouetteTexture, v_texCoord).r;
	if (center > 0.0) {
		terminateInvocation; // inside object silhouette - keep original rendering
	}

	// Search circular region for filled neighbor pixels
	int outInt = int(ceil(in_outlineSize));
	float o2 = in_outlineSize * in_outlineSize;

	for (int y = -outInt; y <= outInt; y++) {
		for (int x = -outInt; x <= outInt; x++) {
			if (float(x * x + y * y) > o2) continue;

			vec2 offset = vec2(float(x), float(y)) * in_texelSize;
			float neighbor = texture(in_silhouetteTexture, v_texCoord + offset).r;

			if (neighbor > 0.0) {
				out_Color = in_outlineColor;
				return;
			}
		}
	}

	// No filled neighbor - not part of the outline
	terminateInvocation;
}
