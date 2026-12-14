package org.atriasoft.ege.render;

import java.util.HashMap;
import java.util.Map;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.etk.math.Vector4f;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.UniformRef;
import org.atriasoft.gale.render.shader.ViewScene;

/**
 * The one writer of the uniforms of ege's drawers (gale/doc/RENDER_R4.md section 3.3): it resolves each name once through the
 * reflection of the program ({@code program.uniform(name)} says the set, the binding and the offset) and writes the value into
 * the {@link UniformData} of that set, whatever the dialect of the program.
 * <ul>
 * <li>a <b>native</b> program has the view in set 0 ({@code in_matrixProjection}, {@code in_matrixView}, the shadow block of
 * {@code gale:view_scene.glsl}: written once per view by {@link ViewSet0}, whose block this binder is given and writes into
 * when asked), the lights in the {@code Draw} block of set 2, the transform in the push constants;</li>
 * <li>a <b>legacy</b> program (OpenGL only, gale/doc/RENDER_API.md section 5.4) has all its loose uniforms in the {@code Draw} block
 * of set 2 and its samplers in set 1.</li>
 * </ul>
 * So the same code that writes {@code in_matrixView}, {@code in_matrixTransformation} or {@code in_lights[0].color} serves a
 * legacy {@code lampPalette} and a native program. A name the program does not have ({@link UniformRef#ABSENT}) is ignored
 * (a legacy program that does not declare {@code in_lights[].radius}); a name that lives in set 1 (the material's static block,
 * written with the material) is refused. {@link #bind} sends the draw block and the push constants to the encoder. Rendering
 * thread only.
 */
public final class DrawBinder {
	private final ShaderProgram program;
	private final UniformData view;
	private final UniformData draw;
	private final UniformData push;
	private final Map<String, UniformRef> refs = new HashMap<>();
	private final Map<String, DrawWriter.Name> names = new HashMap<>();

	/**
	 * A binder for a program.
	 * @param program the program, on the device of the view
	 * @param view the View block of set 0 ({@link ViewSet0#block()}) when the program has a set 0, null otherwise
	 * @throws IllegalArgumentException when the program has a set 0 that is not the view set of {@code gale:view_scene.glsl}
	 *             ({@link ViewScene#set0()}), or a set 0 and no block was given, a Draw set that is not a single ring block, or
	 *             sets this binder does not write
	 */
	public DrawBinder(final ShaderProgram program, final UniformData view) {
		this.program = program;
		final ProgramReflection reflection = program.reflection();
		final SetLayout viewSet = reflection.set(0);
		if (viewSet != null && !viewSet.equals(ViewScene.set0())) {
			throw new IllegalArgumentException(program.label() + ": its set 0 is not the view set of gale:view_scene.glsl (ViewScene.set0()), which"
					+ " ViewSet0 writes (include gale:view_scene.glsl as it is)");
		}
		if (viewSet != null && viewSet.hasRingBlock() && view == null) {
			throw new IllegalArgumentException(program.label() + " has a set 0 (the view): its block is needed");
		}
		this.view = viewSet != null && viewSet.hasRingBlock() ? view : null;
		final SetLayout drawSet = reflection.set(2);
		if (drawSet != null && !drawSet.hasRingBlock()) {
			throw new IllegalArgumentException(program.label() + ": its set 2 has no ring block (the Draw block is binding 0 of set 2)");
		}
		this.draw = drawSet == null ? null : UniformData.forBinding(2, drawSet.binding(0));
		this.push = reflection.pushConstants() == null ? null : UniformData.forPushConstants(reflection.pushConstants());
	}

	/**
	 * The program the binder writes for.
	 * @return the program
	 */
	public ShaderProgram program() {
		return this.program;
	}

	/**
	 * Where a name lives, resolved once per name.
	 * @param name the uniform, as the shader declares it ({@code in_lights[2].color})
	 * @return its reference ({@link UniformRef#ABSENT} when the program has no such uniform)
	 */
	public UniformRef ref(final String name) {
		return this.refs.computeIfAbsent(name, this.program::uniform);
	}

	/**
	 * What {@link DrawWriter} knows of a name, worked out once per name (the program and its reflection do not change).
	 * @param name the uniform
	 * @return the member that holds it and the reason a caller cannot write it
	 */
	DrawWriter.Name name(final String name) {
		DrawWriter.Name known = this.names.get(name);
		if (known == null) {
			known = DrawWriter.nameOf(this, name);
			this.names.put(name, known);
		}
		return known;
	}

	/**
	 * Whether the program has the uniform.
	 * @param name the uniform
	 * @return false for a name the program does not declare
	 */
	public boolean has(final String name) {
		return !ref(name).isAbsent();
	}

	/**
	 * The block a reference is written into.
	 * @param ref a reference of this program
	 * @return the view block (set 0), the draw block (set 2) or the push constants; null for an absent name
	 * @throws IllegalArgumentException for a reference in set 1 (written with the material), in a set the binder does not know, or
	 *             in set 0 when the program has no view block
	 */
	public UniformData data(final UniformRef ref) {
		if (ref.isAbsent()) {
			return null;
		}
		final UniformData data = switch (ref.set()) {
		case UniformRef.PUSH_CONSTANTS -> this.push;
		case 0 -> this.view;
		case 2 -> this.draw;
		default -> null;
		};
		if (data == null) {
			throw new IllegalArgumentException(this.program.label() + ": a uniform in set " + ref.set()
					+ " is not written by a DrawBinder (set 1 is the material's: its block is written with the material)");
		}
		return data;
	}

	private UniformData of(final String name) {
		return data(ref(name));
	}

	/**
	 * Write a matrix.
	 * @param name the uniform
	 * @param value the value
	 */
	public void set(final String name, final Matrix4f value) {
		final UniformData data = of(name);
		if (data != null) {
			data.set(ref(name), value);
		}
	}

	/**
	 * Write a colour (a vec3 takes the three first channels).
	 * @param name the uniform
	 * @param value the value
	 */
	public void set(final String name, final Color value) {
		final UniformData data = of(name);
		if (data != null) {
			data.set(ref(name), value);
		}
	}

	/**
	 * Write a vec2.
	 * @param name the uniform
	 * @param value the value
	 */
	public void set(final String name, final Vector2f value) {
		final UniformData data = of(name);
		if (data != null) {
			data.set(ref(name), value);
		}
	}

	/**
	 * Write a vec3.
	 * @param name the uniform
	 * @param value the value
	 */
	public void set(final String name, final Vector3f value) {
		final UniformData data = of(name);
		if (data != null) {
			data.set(ref(name), value);
		}
	}

	/**
	 * Write a vec4.
	 * @param name the uniform
	 * @param value the value
	 */
	public void set(final String name, final Vector4f value) {
		final UniformData data = of(name);
		if (data != null) {
			data.set(ref(name), value);
		}
	}

	/**
	 * Write floats (a float, a vector or an array of them).
	 * @param name the uniform
	 * @param values the values
	 */
	public void set(final String name, final float... values) {
		final UniformData data = of(name);
		if (data != null) {
			data.set(ref(name), values);
		}
	}

	/**
	 * Write ints.
	 * @param name the uniform
	 * @param values the values
	 */
	public void set(final String name, final int... values) {
		final UniformData data = of(name);
		if (data != null) {
			data.set(ref(name), values);
		}
	}

	/**
	 * The Draw block (set 2) of the program.
	 * @return the block, null when the program has none
	 */
	public UniformData draw() {
		return this.draw;
	}

	/**
	 * The push constants of the program.
	 * @return the values, null when the program has none
	 */
	public UniformData push() {
		return this.push;
	}

	/**
	 * The View block (set 0) the binder writes into.
	 * @return the block, null for a program without a set 0
	 */
	public UniformData view() {
		return this.view;
	}

	/**
	 * Send what the draw needs to the encoder: the Draw block (copied into the ring) and the push constants. The pipeline of the
	 * program is set, and set 0 and set 1 bound, by the caller.
	 * @param encoder the encoder of the pass
	 */
	public void bind(final RenderPassEncoder encoder) {
		if (this.draw != null) {
			encoder.setDrawUniforms(this.draw);
		}
		if (this.push != null) {
			encoder.pushConstants(this.push);
		}
	}
}
