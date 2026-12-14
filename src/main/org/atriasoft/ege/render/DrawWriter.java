package org.atriasoft.ege.render;

import java.util.Set;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.etk.math.Vector4f;
import org.atriasoft.gale.render.BlockMember;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.UniformRef;

/**
 * What a {@link DrawExtras} writes with (lot R4.4a): the uniforms of the program being drawn by name, each name resolved once
 * through its reflection ({@link DrawBinder#ref}) and written into the block of the set it lives in, at its offset. A name the
 * program does not declare is skipped; a name the extras did not declare in {@link DrawExtras#names()} is refused, and so is a name
 * ege writes itself (the members of the draw block and the push constants it fills, the view block of set 0): a caller cannot
 * overwrite what ege writes. {@link MeshDrawer} does not accept extras that declare such a name (one warning, not drawn), so
 * the refusal here is the last guard of a writer used on its own.
 */
public final class DrawWriter {
	private final DrawBinder binder;
	private Set<String> allowed = Set.of();

	DrawWriter(final DrawBinder binder) {
		this.binder = binder;
	}

	/** Allow the names of the object about to write. */
	DrawWriter allow(final Set<String> names) {
		this.allowed = names;
		return this;
	}

	/**
	 * Whether the program declares the uniform, so that a value that costs something to compute is not computed for nothing.
	 * @param name the uniform, as the shader declares it ({@code in_dynamic[2].color})
	 * @return false when the program does not have it
	 */
	public boolean has(final String name) {
		return this.binder.has(name);
	}

	/**
	 * The reason a name cannot be written by a caller.
	 * @param binder the binder of the program being drawn
	 * @param name a uniform, or the member of a block that holds it ({@code in_dynamic} for {@code in_dynamic[2].color})
	 * @return null when the caller may write it, else why not
	 */
	static String refusal(final DrawBinder binder, final String name) {
		return binder.name(name).refusal();
	}

	/** What is known of a uniform name: the block member that holds it, why a caller cannot write it (null: it can), where it lives. */
	record Name(String member, String refusal, UniformRef ref) {
	}

	/** Work out a {@link Name}: the refusal walks the reflection, so a binder keeps it for its program ({@link DrawBinder#name}). */
	static Name nameOf(final DrawBinder binder, final String name) {
		final String member = DrawWriter.memberOf(name);
		return new Name(member, DrawWriter.computeRefusal(binder, name, member), binder.ref(name));
	}

	private static String computeRefusal(final DrawBinder binder, final String name, final String member) {
		if (MeshDrawer.writesItself(member)) {
			return member + " is written by ege";
		}
		final UniformRef ref = binder.ref(name);
		if (!ref.isAbsent() && ref.set() == 0) {
			return name + " lives in the view block (set 0), which ege writes once per view";
		}
		final SetLayout view = binder.program().reflection().set(0);
		if (view != null && view.binding(0) != null && view.binding(0).block() != null) {
			for (final BlockMember inView : view.binding(0).block().members()) {
				if (inView.name().equals(member)) {
					return member + " is in the view block (set 0), which ege writes once per view";
				}
			}
		}
		return null;
	}

	/** The name of the block member that holds a uniform ({@code in_dynamic} for {@code in_dynamic[2].color}). */
	private static String memberOf(final String name) {
		int end = name.length();
		final int bracket = name.indexOf('[');
		final int dot = name.indexOf('.');
		if (bracket >= 0) {
			end = Math.min(end, bracket);
		}
		if (dot >= 0) {
			end = Math.min(end, dot);
		}
		return name.substring(0, end);
	}

	private UniformRef check(final String name) {
		final Name known = this.binder.name(name);
		if (!this.allowed.contains(known.member())) {
			throw new IllegalArgumentException("the extras write " + name + " and did not declare " + known.member() + " in names(): "
					+ this.allowed);
		}
		if (known.refusal() != null) {
			throw new IllegalArgumentException("the extras write " + name + ", which a caller cannot: " + known.refusal());
		}
		return known.ref();
	}

	/**
	 * Write a matrix.
	 * @param name the uniform
	 * @param value the value
	 */
	public void set(final String name, final Matrix4f value) {
		final UniformRef ref = check(name);
		if (!ref.isAbsent()) {
			this.binder.data(ref).set(ref, value);
		}
	}

	/**
	 * Write a colour (a vec3 takes the three first channels).
	 * @param name the uniform
	 * @param value the value
	 */
	public void set(final String name, final Color value) {
		final UniformRef ref = check(name);
		if (!ref.isAbsent()) {
			this.binder.data(ref).set(ref, value);
		}
	}

	/**
	 * Write a vec2.
	 * @param name the uniform
	 * @param value the value
	 */
	public void set(final String name, final Vector2f value) {
		final UniformRef ref = check(name);
		if (!ref.isAbsent()) {
			this.binder.data(ref).set(ref, value);
		}
	}

	/**
	 * Write a vec3.
	 * @param name the uniform
	 * @param value the value
	 */
	public void set(final String name, final Vector3f value) {
		final UniformRef ref = check(name);
		if (!ref.isAbsent()) {
			this.binder.data(ref).set(ref, value);
		}
	}

	/**
	 * Write a vec4.
	 * @param name the uniform
	 * @param value the value
	 */
	public void set(final String name, final Vector4f value) {
		final UniformRef ref = check(name);
		if (!ref.isAbsent()) {
			this.binder.data(ref).set(ref, value);
		}
	}

	/**
	 * Write floats (a float, a vector or an array of them).
	 * @param name the uniform
	 * @param values the values
	 */
	public void set(final String name, final float... values) {
		final UniformRef ref = check(name);
		if (!ref.isAbsent()) {
			this.binder.data(ref).set(ref, values);
		}
	}

	/**
	 * Write ints.
	 * @param name the uniform
	 * @param values the values
	 */
	public void set(final String name, final int... values) {
		final UniformRef ref = check(name);
		if (!ref.isAbsent()) {
			this.binder.data(ref).set(ref, values);
		}
	}

	/**
	 * Write a boolean.
	 * @param name the uniform
	 * @param value the value
	 */
	public void set(final String name, final boolean value) {
		final UniformRef ref = check(name);
		if (!ref.isAbsent()) {
			this.binder.data(ref).set(ref, value);
		}
	}
}
