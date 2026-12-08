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
	// The near plane of the cascade is carried from the previous iteration instead of read as in_cascadeSplits[i - 1]
	// in the branch: on Mesa lavapipe (26.3.1) the JIT reads a uniform block inside a branch no pixel takes through the
	// descriptor pointer of the first pixel, null when that one skipped the shadow code (SIGSEGV at 0x8). The same value,
	// the same picture (gale/doc/RENDER_R4_GAME.md section 9, RENDER_VULKAN.md R6.10).
	float cascadeNear = 0.0;
	for (int i = 0; i < in_cascadeCount - 1; i++) {
		float cascadeFar = in_cascadeSplits[i];
		if (depth < cascadeFar) {
			float cascadeRange = cascadeFar - cascadeNear;
			float blendStart = cascadeFar - cascadeRange * CASCADE_BLEND_BAND;
			if (depth > blendStart) {
				blendFactor = (depth - blendStart) / (cascadeRange * CASCADE_BLEND_BAND);
			}
			return i;
		}
		cascadeNear = cascadeFar;
	}
	return in_cascadeCount - 1;
}
