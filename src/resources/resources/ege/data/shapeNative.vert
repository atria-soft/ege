#version 450

// Native twin of gale's simple3D.vert, the program of the debug shapes (lot R4.3f of gale/doc/RENDER_R4.md, ShapeRenderer): the
// same arithmetic and the same product (projection, view, transformation), a translucent colour (alpha 0.3 as the legacy
// program: the blend is the pipeline's, on for a colour whose alpha is under 1). The projection (depth in [0, 1]) and the view
// are the Draw block of set 2, the transformation and the colour the push constants (80 bytes).
layout(set = 2, binding = 0, std140) uniform Draw {
	mat4 in_matrixProjection;
	mat4 in_matrixView;
};

layout(push_constant, std430) uniform Push {
	mat4 in_matrixTransformation;
	vec4 in_colors;
};

layout(location = 0) in vec3 in_position;

layout(location = 0) out vec4 io_color;

void main() {
	gl_Position = in_matrixProjection * in_matrixView * in_matrixTransformation * vec4(in_position, 1.0);
	io_color = vec4(in_colors.xyz, 0.3);
}
