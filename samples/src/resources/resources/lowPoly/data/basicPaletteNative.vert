#version 450

// A mesh coloured by its palette and lit, native program of the render API (the twin of the legacy
// basicPalette.vert this file replaced, the same arithmetic): the view in the set 0 of gale (gale:view_scene.glsl), the lights in the set 2
// (ege:lights.glsl, written by ege for each draw), the transformation of the entity pushed.
#include "gale:view_scene.glsl"
#include "ege:lights.glsl"

layout(push_constant, std430) uniform Push {
	mat4 in_matrixTransformation;
};

// Input:
layout(location = 0) in vec3 in_position;
layout(location = 1) in vec2 in_textureCoords;
layout(location = 2) in vec3 in_normal;

const float in_numberOfRows = 1;
const vec2 in_offset = vec2(0.0, 0.0);

// Configuration of the FOV ==> TODO: Set it in parameter uniform ...
const float c_density = 0.007;
const float c_gradient = 1.5;

// output:
layout(location = 0) out vec2 io_textureCoords;
layout(location = 1) out vec3 io_surfaceNormal;
layout(location = 2) out vec3 io_toCameraVector;
// The build does not take arrays between the stages: one varying per light, an array of them in the fragment shader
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

	io_fowVisibility = exp(-pow((distance * c_density), c_gradient));
	io_fowVisibility = clamp(io_fowVisibility, 0.0, 1.0);
}
