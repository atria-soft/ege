#version 450

// Native twin of shadowMaterial.frag (lot R4.3c of gale/doc/RENDER_R4.md): the same arithmetic, the view and the shadow maps in the set 0
// of gale, the texture and the material in the set 1, the lights in the set 2 (ege:lights.glsl). The projection is the only thing that
// is not the legacy one (depth in [0, 1], written by ege), the matrices of the lights are, so the shadows compare the same depths.
#extension GL_EXT_terminate_invocation : require
#include "gale:view_scene.glsl"
#include "ege:lights.glsl"
// Constants, computeBias and selectCascade of the cascaded shadows over the View block (ege's shadow/csm_view.glsl)
#include "ege:shadow/csm_view.glsl"

layout(set = 1, binding = 0) uniform sampler2D in_textureBase;
struct MaterialFactors {
	vec3 ambientFactor;
	vec3 diffuseFactor;
	vec3 specularFactor;
	float shininess;
};
layout(set = 1, binding = 1, std140) uniform Material {
	MaterialFactors in_material;
};


layout(location = 0) in vec2 io_textureCoords;
layout(location = 1) in vec3 io_surfaceNormal;
layout(location = 2) in vec3 io_toCameraVector;
layout(location = 3) in vec3 io_toLightVector0;
layout(location = 4) in vec3 io_toLightVector1;
layout(location = 5) in vec3 io_toLightVector2;
layout(location = 6) in vec3 io_toLightVector3;
layout(location = 7) in vec3 io_toLightVector4;
layout(location = 8) in vec3 io_toLightVector5;
layout(location = 9) in vec3 io_toLightVector6;
layout(location = 10) in vec3 io_toLightVector7;
// FOW: Fog Of War result calculation
layout(location = 11) in float io_fowVisibility;
// Shadow mapping
layout(location = 12) in vec4 io_fragPosLightSpace0;
layout(location = 13) in vec4 io_fragPosLightSpace1;
layout(location = 14) in vec4 io_fragPosLightSpace2;
layout(location = 15) in vec4 io_fragPosLightSpace3;
layout(location = 16) in vec4 io_fragPosLightSpace4;
layout(location = 17) in vec4 io_fragPosLightSpace5;
layout(location = 18) in vec4 io_fragPosLightSpace6;
layout(location = 19) in vec4 io_fragPosLightSpace7;
layout(location = 20) in vec4 io_fragPosLightSpace8;
layout(location = 21) in vec4 io_fragPosLightSpace9;
layout(location = 22) in vec4 io_fragPosLightSpace10;
layout(location = 23) in vec4 io_fragPosLightSpace11;
// Distance from camera (for cascade selection)
layout(location = 24) in float io_distanceFromCamera;

// global color of the sky
const vec3 in_sky_color = vec3(0.5, 0.7, 1.0);

// output:
layout(location = 0) out vec4 out_Color;

// PCF shadow calculation using hardware shadow comparison (sampler2DShadow).
// Each textureLod() call performs a bilinear-interpolated depth comparison,
// yielding a smooth 0.0-1.0 value per sample instead of hard 0/1.
// The PCF kernel averages multiple such samples for even smoother edges.
float calculateShadow(vec4 fragPosLightSpace, sampler2DShadow shadowTex, float bias) {
	vec3 projCoords = fragPosLightSpace.xyz / fragPosLightSpace.w;
	projCoords = projCoords * 0.5 + 0.5;
	// Fragment outside light frustum = not in shadow
	if (projCoords.z > 1.0) {
		return 0.0;
	}
	float refDepth = projCoords.z - bias;
	float shadow = 0.0;
	vec2 texelSize = 1.0 / textureSize(shadowTex, 0);
	int halfK = in_pcfHalfKernel;
	int sampleCount = 0;
	for (int x = -halfK; x <= halfK; x++) {
		for (int y = -halfK; y <= halfK; y++) {
			// textureLod() on sampler2DShadow returns the interpolated comparison result (0.0-1.0). Level 0, not the implicit level of
			// texture(): after terminateInvocation a quad may be partly terminated, and its derivatives are undefined. The maps have a
			// single level, so it is the level the implicit choice gave.
			shadow += textureLod(shadowTex, vec3(projCoords.xy + vec2(x, y) * texelSize, refDepth), 0.0);
			sampleCount++;
		}
	}
	// Invert: texture() returns 1.0 when lit (depth <= ref), we want 1.0 when shadowed
	return 1.0 - shadow / float(sampleCount);
}

void main(void) {
	// the varyings, as the arrays the legacy shader reads
	vec3 io_toLightVector[MAX_LIGHT_NUMBER] = vec3[MAX_LIGHT_NUMBER](io_toLightVector0, io_toLightVector1, io_toLightVector2, io_toLightVector3, io_toLightVector4, io_toLightVector5, io_toLightVector6, io_toLightVector7);
	vec4 io_fragPosLightSpace[MAX_SHADOW_MAPS] = vec4[MAX_SHADOW_MAPS](io_fragPosLightSpace0, io_fragPosLightSpace1, io_fragPosLightSpace2, io_fragPosLightSpace3, io_fragPosLightSpace4, io_fragPosLightSpace5, io_fragPosLightSpace6, io_fragPosLightSpace7, io_fragPosLightSpace8, io_fragPosLightSpace9, io_fragPosLightSpace10, io_fragPosLightSpace11);
	// disable transparency elements in the texture ...
	vec4 textureColour = texture(in_textureBase, io_textureCoords);
	if (textureColour.a < 0.5) {
		// not discard: with --target-env=vulkan1.3 glslc makes it a demote that spirv-cross cannot write as GLSL
		terminateInvocation;
	}

	vec3 unitNormal = normalize(io_surfaceNormal);
	vec3 unitVectorToCamera = normalize(io_toCameraVector);
	vec3 totalDiffuse = vec3(0.0);
	vec3 totalSpecular = vec3(0.0);
	for (int iii = 0; iii < MAX_LIGHT_NUMBER; iii++) {
		float distance = length(io_toLightVector[iii]);
		float attenuationFactor = in_lights[iii].attenuation.x + (in_lights[iii].attenuation.y * distance) + (in_lights[iii].attenuation.z * distance * distance);
		vec3 unitLightVector = normalize(io_toLightVector[iii]);
		float nDot1 = dot(unitNormal, unitLightVector);
		float brightness = max(nDot1, 0.0);
		vec3 lightDirection = -unitLightVector;
		vec3 reflectedLightDirection = reflect(lightDirection, unitNormal);
		float specularFactor = dot(reflectedLightDirection, unitVectorToCamera);
		specularFactor = max(specularFactor, 0.0);
		// No specular on faces facing away from the light
		float damperFactor = nDot1 > 0.0 ? pow(specularFactor, in_material.shininess) : 0.0;
		// Spot light cone attenuation
		float spotFactor = 1.0;
		if (in_lights[iii].cutoffCos > 0.0) {
			float theta = dot(-unitLightVector, normalize(in_lights[iii].direction));
			float outerCos = in_lights[iii].cutoffCos;
			float innerCos = in_lights[iii].cutoffCosInner;
			spotFactor = clamp((theta - outerCos) / max(innerCos - outerCos, 0.001), 0.0, 1.0);
		}
		vec3 diffuse = (brightness * in_lights[iii].color * spotFactor) / attenuationFactor;
		vec3 finalSpecular = (damperFactor * in_material.specularFactor.x * in_lights[iii].color * spotFactor) / attenuationFactor;
		totalDiffuse = totalDiffuse + diffuse;
		totalSpecular = totalSpecular + finalSpecular;
	}
	// Light-direction ambient: faces facing or perpendicular to main light get full
	// ambient, faces opposite the light are attenuated down to 30%.
	// This reveals surface variation even without direct lighting.
	vec3 mainLightDir = normalize(io_toLightVector[0]);
	float nDotL = dot(unitNormal, mainLightDir);
	// nDotL >= 0 → 1.0 (facing or perpendicular), nDotL = -1 → 0.3 (opposite)
	float ambientScale = nDotL >= 0.0 ? 1.0 : mix(1.0, 0.3, -nDotL);
	vec3 ambientColor = vec3(0.15) * ambientScale;
	// Tint ambient with first light color for natural day/night variation.
	// Use a very low floor so night is truly dark (starlight level).
	vec3 lightTint = max(in_lights[0].color, vec3(0.05));
	ambientColor *= lightTint;
	totalDiffuse = max(totalDiffuse, ambientColor);

	// Sun brightness: used to fade shadows and fog at night
	float sunBrightness = max(max(in_lights[0].color.r, in_lights[0].color.g), in_lights[0].color.b);

	// Apply CSM shadows (fade out as sun goes down)
	if (in_shadowCasterCount > 0 && in_cascadeCount > 0 && sunBrightness > 0.01) {
		// Compute adaptive bias from surface normal vs first light direction
		vec3 lightDir = normalize(io_toLightVector[0]);
		float bias = computeBias(unitNormal, lightDir);

		float blendFactor;
		int cascade = selectCascade(io_distanceFromCamera, blendFactor);
		float maxShadow = 0.0;
		for (int caster = 0; caster < in_shadowCasterCount; caster++) {
			int mapIndex = caster * in_cascadeCount + cascade;
			if (mapIndex < MAX_SHADOW_MAPS) {
				float shadowVal = calculateShadow(io_fragPosLightSpace[mapIndex], in_shadowMap[mapIndex], bias);
				// Blend with next cascade if in the transition zone
				if (blendFactor > 0.0 && cascade + 1 < in_cascadeCount) {
					int nextMapIndex = caster * in_cascadeCount + cascade + 1;
					if (nextMapIndex < MAX_SHADOW_MAPS) {
						float nextShadowVal = calculateShadow(io_fragPosLightSpace[nextMapIndex], in_shadowMap[nextMapIndex], bias);
						shadowVal = mix(shadowVal, nextShadowVal, blendFactor);
					}
				}
				maxShadow = max(maxShadow, shadowVal);
			}
		}
		// Fade shadow strength with sun brightness so dusk/night is not darker than day
		maxShadow *= clamp(sunBrightness, 0.0, 1.0);
		// Shadows attenuate diffuse and specular (shadows are not fully black)
		totalDiffuse *= (1.0 - maxShadow * 0.7);
		totalSpecular *= (1.0 - maxShadow);
	}

	out_Color = vec4(totalDiffuse, 1.0) * textureColour + vec4(totalSpecular, 1.0);
	// Fog color adapts to lighting: bright sky during day, dark at night
	vec3 fogColor = in_sky_color * sunBrightness;
	out_Color = mix(vec4(fogColor, 1.0), out_Color, io_fowVisibility);
}
