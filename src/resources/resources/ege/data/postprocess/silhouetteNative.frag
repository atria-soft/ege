#version 450

// Native twin of silhouette.frag: white where the mesh is, into the R8 target of the entity (the mask the effects sample).
layout(location = 0) out vec4 out_Color;

void main(void) {
	out_Color = vec4(1.0, 1.0, 1.0, 1.0);
}
