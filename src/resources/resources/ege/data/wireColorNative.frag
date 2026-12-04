#version 450

// Native twin of wireColor.frag: red, as the legacy one (its vertex colour is not used there either).
layout(location = 0) in vec4 io_color;

layout(location = 0) out vec4 out_Color;

void main() {
	out_Color = vec4(1.0, 0.0, 0.0, 1.0);
}
