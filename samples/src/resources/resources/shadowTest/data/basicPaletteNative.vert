#version 450

// Native twin of shadowMaterial.vert and basicPalette.vert (the same text): the view in the set 0 of gale, the lights in the
// set 2 (ege:lights.glsl), the transformation pushed. Same arithmetic as the legacy one.
#include "gale:view_scene.glsl"
#include "ege:lights.glsl"
#include "ege:shadow/csm_view.glsl"

layout(push_constant, std430) uniform Push {
	mat4 in_matrixTransformation;
};

// Input:
layout(location = 0) in vec3 in_position;
layout(location = 1) in vec2 in_textureCoords;
layout(location = 2) in vec3 in_normal;

const float in_numberOfRows = 1;
const vec2 in_offset = vec2(0.0, 0.0);

// Configuration of the FOV
const float c_density = 0.007;
const float c_gradient = 1.5;

// output:
layout(location = 0) out vec2 io_textureCoords;
layout(location = 1) out vec3 io_surfaceNormal;
layout(location = 2) out vec3 io_toCameraVector;
// The build does not take arrays between the stages: one varying per light and per shadow map, an array of them in the fragment shader
layout(location = 3) out vec3 io_toLightVector0;
layout(location = 4) out vec3 io_toLightVector1;
layout(location = 5) out vec3 io_toLightVector2;
layout(location = 6) out vec3 io_toLightVector3;
layout(location = 7) out vec3 io_toLightVector4;
layout(location = 8) out vec3 io_toLightVector5;
layout(location = 9) out vec3 io_toLightVector6;
layout(location = 10) out vec3 io_toLightVector7;
// FOW: Fog Of War result calculation
layout(location = 11) out float io_fowVisibility;
// Shadow mapping: fragment position in each shadow map's clip space
layout(location = 12) out vec4 io_fragPosLightSpace0;
layout(location = 13) out vec4 io_fragPosLightSpace1;
layout(location = 14) out vec4 io_fragPosLightSpace2;
layout(location = 15) out vec4 io_fragPosLightSpace3;
layout(location = 16) out vec4 io_fragPosLightSpace4;
layout(location = 17) out vec4 io_fragPosLightSpace5;
layout(location = 18) out vec4 io_fragPosLightSpace6;
layout(location = 19) out vec4 io_fragPosLightSpace7;
layout(location = 20) out vec4 io_fragPosLightSpace8;
layout(location = 21) out vec4 io_fragPosLightSpace9;
layout(location = 22) out vec4 io_fragPosLightSpace10;
layout(location = 23) out vec4 io_fragPosLightSpace11;
// Distance from camera (for cascade selection in fragment shader)
layout(location = 24) out float io_distanceFromCamera;

void main(void) {
	vec4 worldPosition = in_matrixTransformation * vec4(in_position, 1.0);
	vec4 positionRelativeToCam = in_matrixView * worldPosition;
	gl_Position = in_matrixProjection * positionRelativeToCam;
	io_textureCoords = (in_textureCoords / in_numberOfRows) + in_offset;

	io_surfaceNormal = (in_matrixTransformation * vec4(in_normal, 0.0)).xyz;
	io_toLightVector0 = in_lights[0].position - worldPosition.xyz;
	io_toLightVector1 = in_lights[1].position - worldPosition.xyz;
	io_toLightVector2 = in_lights[2].position - worldPosition.xyz;
	io_toLightVector3 = in_lights[3].position - worldPosition.xyz;
	io_toLightVector4 = in_lights[4].position - worldPosition.xyz;
	io_toLightVector5 = in_lights[5].position - worldPosition.xyz;
	io_toLightVector6 = in_lights[6].position - worldPosition.xyz;
	io_toLightVector7 = in_lights[7].position - worldPosition.xyz;
	io_toCameraVector = (inverse(in_matrixView) * vec4(0.0, 0.0, 0.0, 1.0)).xyz - worldPosition.xyz;

	float distance = length(positionRelativeToCam.xyz);
	io_distanceFromCamera = distance;

	io_fowVisibility = exp(-pow((distance * c_density), c_gradient));
	io_fowVisibility = clamp(io_fowVisibility, 0.0, 1.0);

	// Compute fragment position in each shadow map's clip space
	int totalMaps = in_shadowCasterCount * in_cascadeCount;
	if (totalMaps > 0) {
		io_fragPosLightSpace0 = in_lightSpaceMatrix[0] * worldPosition;
	}
	if (totalMaps > 1) {
		io_fragPosLightSpace1 = in_lightSpaceMatrix[1] * worldPosition;
	}
	if (totalMaps > 2) {
		io_fragPosLightSpace2 = in_lightSpaceMatrix[2] * worldPosition;
	}
	if (totalMaps > 3) {
		io_fragPosLightSpace3 = in_lightSpaceMatrix[3] * worldPosition;
	}
	if (totalMaps > 4) {
		io_fragPosLightSpace4 = in_lightSpaceMatrix[4] * worldPosition;
	}
	if (totalMaps > 5) {
		io_fragPosLightSpace5 = in_lightSpaceMatrix[5] * worldPosition;
	}
	if (totalMaps > 6) {
		io_fragPosLightSpace6 = in_lightSpaceMatrix[6] * worldPosition;
	}
	if (totalMaps > 7) {
		io_fragPosLightSpace7 = in_lightSpaceMatrix[7] * worldPosition;
	}
	if (totalMaps > 8) {
		io_fragPosLightSpace8 = in_lightSpaceMatrix[8] * worldPosition;
	}
	if (totalMaps > 9) {
		io_fragPosLightSpace9 = in_lightSpaceMatrix[9] * worldPosition;
	}
	if (totalMaps > 10) {
		io_fragPosLightSpace10 = in_lightSpaceMatrix[10] * worldPosition;
	}
	if (totalMaps > 11) {
		io_fragPosLightSpace11 = in_lightSpaceMatrix[11] * worldPosition;
	}
}
