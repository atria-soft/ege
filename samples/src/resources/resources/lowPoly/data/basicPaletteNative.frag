#version 450

// The twin of the legacy basicPalette.frag of this sample, native program of the render API: the same arithmetic, the lights in
// the set 2 (ege:lights.glsl), the palette texture of the component in its set 1.
#include "ege:lights.glsl"

layout(set = 1, binding = 0) uniform sampler2D in_textureBase;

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
	// keep material:
	vec3 tex_ambientFactor = texture(in_textureBase, vec2(io_textureCoords.x, 4.5 / 8.0)).xyz;
	vec4 textureColour = texture(in_textureBase, io_textureCoords);
	vec3 tex_specularFactor = texture(in_textureBase, vec2(io_textureCoords.x, 2.5 / 8.0)).xyz;
	float tex_shininess = texture(in_textureBase, vec2(io_textureCoords.x, 6.5 / 8.0)).x;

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
		float damperFactor = pow(specularFactor, tex_shininess);
		vec3 diffuse = (brightness * in_lights[iii].color) / attenuationFactor;
		vec3 finalSpecular = (damperFactor * tex_specularFactor.x * in_lights[iii].color) / attenuationFactor; // TODO: Remove the x ....
		totalDiffuse = totalDiffuse + diffuse;
		totalSpecular = totalSpecular + finalSpecular;
	}

	out_Color = (vec4(totalDiffuse, 1.0) * 0.5 + 0.5) * textureColour;
}
