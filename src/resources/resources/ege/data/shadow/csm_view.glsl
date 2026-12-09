// Cascaded shadow maps for the native programs: the same constants and functions as csm.glsl, over the set 0 of gale
// (gale:view_scene.glsl: the counts, the splits and the PCF kernel are members of the View block, the maps its binding 1)
// instead of loose uniforms. Include it after the version line and after #include "gale:view_scene.glsl".
// A change of the cascade selection or of the bias is made in csm.glsl and here together.
const int MAX_SHADOW_MAPS = 12; // MAX_CASTERS(3) * MAX_CASCADES(4)
const int MAX_CASCADES = 4;
// Fraction of a cascade range blended with the next one
const float CASCADE_BLEND_BAND = 0.1;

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
	// Straight-line code, no loop and no uniform read in a branch: on Mesa lavapipe (26.3.1) the JIT keeps the descriptor
	// pointer of a uniform block per pixel and, inside a loop or a branch, takes it from the first pixel that entered
	// (SIGSEGV at 0x8 when that pixel is not the first of its group: seen on in_cascadeSplits[i] at i == 0, and before on
	// in_cascadeSplits[i - 1]). The splits are read once, with constant indices, then the lowest cascade whose far plane is
	// past the fragment wins: the same values and the same picture as the loop over the cascades
	// (gale/doc/RENDER_R4_GAME.md section 9, RENDER_VULKAN.md R6.10).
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
