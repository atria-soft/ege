// Cascaded shadow maps, the part every receiving shader shares (ege ShadowRender's uniforms).
// Pulled in by the include directive of ShaderAssembler (file shadow/csm.glsl), after the #version line.
// The shader keeps what differs: how a fragment is projected into a shadow map, the sampling and the use
// of the result. A change of the cascade selection, the bias or the uniforms is made here, once.
const int MAX_SHADOW_MAPS = 12; // MAX_CASTERS(3) * MAX_CASCADES(4)
const int MAX_CASCADES = 4;
// Fraction of a cascade range blended with the next one
const float CASCADE_BLEND_BAND = 0.1;

// CSM shadow uniforms (ege ShadowRender)
uniform int in_shadowCasterCount;
uniform int in_cascadeCount;
uniform sampler2DShadow in_shadowMap[MAX_SHADOW_MAPS];
uniform float in_cascadeSplits[MAX_CASCADES];
// PCF kernel half-size: 0 = hard (1x1), 1 = medium (3x3), 2 = soft (5x5)
uniform int in_pcfHalfKernel;

// Adaptive slope-scaled bias to reduce shadow acne on angled surfaces.
// Keep values very small: polygon offset handles most of the bias.
float computeBias(vec3 normal, vec3 lightDir) {
	float cosTheta = abs(dot(normal, lightDir));
	return max(0.001 * (1.0 - cosTheta), 0.0002);
}

// Select the cascade index of a fragment at view distance `depth` and compute the blend factor with the next
// cascade: 0.0 means fully in the selected cascade, above 0.0 blending towards the next one (the last
// CASCADE_BLEND_BAND fraction of the range of the cascade).
int selectCascade(float depth, out float blendFactor) {
	blendFactor = 0.0;
	// Straight-line code, written after what was observed on Mesa lavapipe (26.3.1), the cause not pinned: with a loop over the
	// cascades the fragment JIT crashed (SIGSEGV at 0x8) in 4 runs of 7, first on in_cascadeSplits[i - 1], then on
	// in_cascadeSplits[i] at i == 0. The splits are now read once with constant indices and the lowest cascade whose far
	// plane is past the fragment wins: the same values and the same picture, 6 runs of 6 without a crash. Other reads of the
	// uniform blocks in loops and branches (sunShadow, the caller) run clean, so this is no rule to follow: it is what
	// worked (gale/doc/RENDER_R4_GAME.md section 9, RENDER_VULKAN.md R6.10).
	int lastCascade = in_cascadeCount - 1;
	float split0 = in_cascadeSplits[0];
	float split1 = in_cascadeSplits[1];
	float split2 = in_cascadeSplits[2];
	int cascade = lastCascade;
	float cascadeNear = 0.0;
	float cascadeFar = 0.0;
	if (2 < lastCascade && depth < split2) {
		cascade = 2;
		cascadeNear = split1;
		cascadeFar = split2;
	}
	if (1 < lastCascade && depth < split1) {
		cascade = 1;
		cascadeNear = split0;
		cascadeFar = split1;
	}
	if (0 < lastCascade && depth < split0) {
		cascade = 0;
		cascadeNear = 0.0;
		cascadeFar = split0;
	}
	if (cascade < lastCascade) {
		float cascadeRange = cascadeFar - cascadeNear;
		float blendStart = cascadeFar - cascadeRange * CASCADE_BLEND_BAND;
		if (depth > blendStart) {
			blendFactor = (depth - blendStart) / (cascadeRange * CASCADE_BLEND_BAND);
		}
	}
	return cascade;
}
