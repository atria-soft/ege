#version 450

// The twin of the legacy basicMaterial.frag, native program of the render API: the same arithmetic, the lights in the set 2
// (ege:lights.glsl), the texture and the material of the component in its set 1. The sky fog is the one of the legacy shader.
#extension GL_EXT_terminate_invocation : require
#include "ege:lights.glsl"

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

// global color of the sky ... needed to have a better color for the FOW
const vec3 in_sky_color = vec3(1.0, 1.0, 1.0);

// output:
layout(location = 0) out vec4 out_Color;

void main(void) {
	// the varyings, as the array the legacy shader reads
	vec3 io_toLightVector[MAX_LIGHT_NUMBER] = vec3[MAX_LIGHT_NUMBER](io_toLightVector0, io_toLightVector1, io_toLightVector2, io_toLightVector3, io_toLightVector4, io_toLightVector5, io_toLightVector6, io_toLightVector7);
	// disable transparency elements in the texture ...
	// Can be set at the start of the shader ...
	vec4 textureColour = texture(in_textureBase, io_textureCoords);
	if (textureColour.a < 0.5) {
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
		float damperFactor = pow(specularFactor, in_material.shininess);
		vec3 diffuse = (brightness * in_lights[iii].color) / attenuationFactor;
		vec3 finalSpecular = (damperFactor * in_material.specularFactor.x * in_lights[iii].color) / attenuationFactor; // TODO: Remove the x ....
		totalDiffuse = totalDiffuse + diffuse;
		totalSpecular = totalSpecular + finalSpecular;
	}
	// the 0.2 represent the ambiant lightning ==> maybe set an uniform for this
	totalDiffuse = max(totalDiffuse, 0.3);

	out_Color = vec4(totalDiffuse, 1.0) * textureColour + vec4(totalSpecular, 1.0);
	out_Color = mix(vec4(in_sky_color, 1.0), out_Color, io_fowVisibility);
}
