#version 450

// Native twin of labLit.vert, the lit triangles of the lab kit (org.atriasoft.ege.lab.LabRenderer): world positions, one normal
// per face (flat shading), one colour per vertex (its alpha: the opacity of a translucent overlay). The projection and the view
// are the View block of the set 0 of gale; in_grid (1 while the ground is drawn) is a push constant, passed on to the fragment stage.
#include "gale:view_scene.glsl"

layout(push_constant, std430) uniform Push {
	int in_grid;
};

layout(location = 0) in vec3 in_position;
layout(location = 2) in vec3 in_normal;
layout(location = 3) in vec4 in_colors;

layout(location = 0) out vec4 io_color;
layout(location = 1) out vec3 io_normal;
layout(location = 2) out vec3 io_worldPosition;
// Depth in front of the camera: picks the shadow cascade (ege fits them along the view depth).
layout(location = 3) out float io_viewDepth;
layout(location = 4) flat out int io_grid;

void main() {
	vec4 relative = in_matrixView * vec4(in_position, 1.0);
	gl_Position = in_matrixProjection * relative;
	io_color = in_colors;
	io_normal = in_normal;
	io_worldPosition = in_position;
	io_viewDepth = -relative.z;
	io_grid = in_grid;
}
