#version 450

// Native twin of labLit.frag, the lit triangles of the lab kit (labLitNative.vert): a hemisphere ambient (sky above, ground
// below) and the sun, of which the cascaded shadows of ege's shadow engine take a share. Each face is lit on the side the eye
// sees: the winding of the shapes does not matter. The ground (in_grid = 1) draws its lines every 1, 5 and 25 m, and the axes
// through the origin: X (east) red, Z (south) blue.
// The shadows are the set 0 of gale (the light-space matrices, the splits, the counts and the maps: a view with no shadow, such
// as one along an axis, says so by in_shadowCasterCount = 0); the constants, computeBias and selectCascade are csm_view.glsl.
// The ground writes the depth of its plane at the pixel, from its interpolated world position: its quad of 4 km is cut by the
// near plane, and the depth the rasterizer interpolates from the vertices that cut makes in floating point is off by up to 100
// units of a 24-bit buffer in a view of the lab, in front of the plane (the ground then took the pixels where a wall or a trunk
// meets it). The other triangles write the depth of the rasterizer as before.
#include "gale:view_scene.glsl"
#include "ege:shadow/csm_view.glsl"

layout(location = 0) in vec4 io_color;
layout(location = 1) in vec3 io_normal;
layout(location = 2) in vec3 io_worldPosition;
layout(location = 3) in float io_viewDepth;
layout(location = 4) flat in int io_grid;

// The sun of the lab and its light (set 2, written once per view): the eye, the unit direction towards the sun, its light, the
// ambient light from the sky and from the ground, the share of the sunlight a full shadow takes away.
layout(set = 2, binding = 0, std140) uniform Draw {
	vec3 in_eye;
	vec3 in_toSun;
	vec3 in_sunColor;
	vec3 in_skyAmbient;
	vec3 in_groundAmbient;
	float in_shadowStrength;
};

layout(location = 0) out vec4 out_Color;

// ---- Cascaded shadow maps: COPIED CODE (dementia surface.frag, eMapRender terrain.frag) ----------
// (the bias and the cascade selection are shadow/csm_view.glsl, included above)
// Hardware comparison of shadow map mapIndex at coord (xy, reference depth): 1.0 lit, 0.0 in shadow. Each map is read through a
// constant index, as the legacy shader's GLSL 4.00 asked: the arithmetic stays the facade's.
float shadowSample(int mapIndex, vec3 coord) {
	switch (mapIndex) {
	case 0: return textureLod(in_shadowMap[0], coord, 0.0);
	case 1: return textureLod(in_shadowMap[1], coord, 0.0);
	case 2: return textureLod(in_shadowMap[2], coord, 0.0);
	case 3: return textureLod(in_shadowMap[3], coord, 0.0);
	case 4: return textureLod(in_shadowMap[4], coord, 0.0);
	case 5: return textureLod(in_shadowMap[5], coord, 0.0);
	case 6: return textureLod(in_shadowMap[6], coord, 0.0);
	case 7: return textureLod(in_shadowMap[7], coord, 0.0);
	case 8: return textureLod(in_shadowMap[8], coord, 0.0);
	case 9: return textureLod(in_shadowMap[9], coord, 0.0);
	case 10: return textureLod(in_shadowMap[10], coord, 0.0);
	case 11: return textureLod(in_shadowMap[11], coord, 0.0);
	}
	return 1.0;
}

// PCF shadow of one shadow map: 1.0 in full shadow, 0.0 lit.
float calculateShadow(int mapIndex, float bias) {
	vec4 fragPosLightSpace = in_lightSpaceMatrix[mapIndex] * vec4(io_worldPosition, 1.0);
	vec3 projCoords = fragPosLightSpace.xyz / fragPosLightSpace.w;
	projCoords = projCoords * 0.5 + 0.5;
	if (projCoords.z > 1.0) {
		return 0.0;
	}
	float refDepth = projCoords.z - bias;
	float lit = 0.0;
	vec2 texelSize = 1.0 / textureSize(in_shadowMap[0], 0);
	int halfK = in_pcfHalfKernel;
	int sampleCount = 0;
	for (int x = -halfK; x <= halfK; x++) {
		for (int y = -halfK; y <= halfK; y++) {
			lit += shadowSample(mapIndex, vec3(projCoords.xy + vec2(x, y) * texelSize, refDepth));
			sampleCount++;
		}
	}
	return 1.0 - lit / float(sampleCount);
}

// How much of the sun the fragment misses, 0 (lit) to 1 (in shadow).
float sunShadow(vec3 normal, vec3 toSun) {
	float bias = computeBias(normal, toSun);
	float blendFactor;
	int cascade = selectCascade(io_viewDepth, blendFactor);
	float maxShadow = 0.0;
	for (int caster = 0; caster < in_shadowCasterCount; caster++) {
		int mapIndex = caster * in_cascadeCount + cascade;
		if (mapIndex < MAX_SHADOW_MAPS) {
			float shadowVal = calculateShadow(mapIndex, bias);
			if (blendFactor > 0.0 && cascade + 1 < in_cascadeCount) {
				int nextMapIndex = caster * in_cascadeCount + cascade + 1;
				if (nextMapIndex < MAX_SHADOW_MAPS) {
					shadowVal = mix(shadowVal, calculateShadow(nextMapIndex, bias), blendFactor);
				}
			}
			maxShadow = max(maxShadow, shadowVal);
		}
	}
	return maxShadow;
}
// ---- End of the copied cascaded shadow code ---------------------------------------------------------

// Coverage (0 to 1) of the lines of a grid of `spacing` metres at the ground point p, about `width` pixels wide;
// faded out where they would come closer than a few pixels to each other.
float gridLines(vec2 p, float spacing, float width) {
	vec2 coord = p / spacing;
	vec2 perPixel = max(fwidth(coord), vec2(1.0e-6));
	vec2 distance = abs(fract(coord - 0.5) - 0.5) / perPixel;
	float line = 1.0 - min(min(distance.x, distance.y) / width, 1.0);
	float fade = 1.0 - smoothstep(0.08, 0.25, max(perPixel.x, perPixel.y));
	return line * fade;
}

// Coverage of the line where the ground coordinate v is 0, about `width` pixels wide.
float axisLine(float v, float width) {
	return 1.0 - min(abs(v) / max(fwidth(v), 1.0e-6) / width, 1.0);
}

void main(void) {
	vec3 normal = normalize(io_normal);
	if (dot(normal, in_eye - io_worldPosition) < 0.0) {
		normal = -normal;
	}
	vec3 albedo = io_color.rgb;
	if (io_grid != 0) {
		vec2 p = io_worldPosition.xz;
		float lines = max(gridLines(p, 1.0, 1.0) * 0.16, max(gridLines(p, 5.0, 1.4) * 0.32,
				gridLines(p, 25.0, 2.0) * 0.5));
		albedo = mix(albedo, vec3(0.16, 0.18, 0.14), lines);
		albedo = mix(albedo, vec3(0.75, 0.16, 0.12), axisLine(p.y, 2.0) * 0.8);
		albedo = mix(albedo, vec3(0.14, 0.30, 0.80), axisLine(p.x, 2.0) * 0.8);
	}
	float shadow = 0.0;
	if (in_shadowCasterCount > 0 && in_cascadeCount > 0) {
		shadow = sunShadow(normal, in_toSun);
	}
	vec3 ambient = mix(in_groundAmbient, in_skyAmbient, 0.5 + 0.5 * normal.y);
	vec3 direct = in_sunColor * (max(dot(normal, in_toSun), 0.0) * (1.0 - in_shadowStrength * shadow));
	out_Color = vec4(albedo * (ambient + direct), io_color.a);
	if (io_grid != 0) {
		vec4 clip = in_matrixProjection * (in_matrixView * vec4(io_worldPosition, 1.0));
		gl_FragDepth = clip.z / clip.w;
	} else {
		gl_FragDepth = gl_FragCoord.z;
	}
}
