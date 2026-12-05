// The lights of a draw, for the native programs of ege (and of the modules that draw with its components): the set 2,
// binding 0, a ring block written by org.atriasoft.ege.render.LightBlock for each draw. The members are those of the
// legacy "uniform Light in_lights[8]" (80 bytes each in std140), so a shader moves from one to the other by its include.
// Two members for two meanings: radius is the size of the light source (ege's programs read it), range is how far the light
// reaches (the terrain's programs read it: no light from this distance on). The range is the last 4 bytes of the 80.
// The rule for a shader that reads range: 0 means unlimited, so `if (range <= 0.0 || dist < range)` lights the fragment (a light
// that has none, a sun, an empty slot of the block are 0 and must not fade to nothing).
// Include it after the #version 450 line: #include "ege:lights.glsl"
struct Light {
	vec3 color;
	vec3 position;
	vec3 attenuation;
	vec3 direction;        // spot light direction (zero = point light)
	float cutoffCos;       // cosine of outer cone half-angle (0 = point light)
	float cutoffCosInner;  // cosine of inner cone half-angle (full intensity inside)
	float radius;          // physical radius of the light source (0 = point)
	float range;           // reach of the light, metres (0 = unlimited): the terrain fades the light out from there
};
const int MAX_LIGHT_NUMBER = 8;
layout(set = 2, binding = 0, std140) uniform Draw {
	Light in_lights[MAX_LIGHT_NUMBER];
};
