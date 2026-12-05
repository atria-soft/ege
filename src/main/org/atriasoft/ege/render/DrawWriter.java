package org.atriasoft.ege.render;

import java.util.Set;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.etk.math.Vector4f;
import org.atriasoft.gale.render.UniformRef;

/**
 * What a {@link DrawExtras} writes with (lot R4.4a): the uniforms of the program being drawn by name, each name resolved once
 * through its reflection ({@link DrawBinder#ref}) and written into the block of the set it lives in, at its offset. A name the
 * program does not declare is skipped; a name the extras did not declare in {@link DrawExtras#names()} is refused, so that a
 * caller cannot overwrite what ege writes by mistake.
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

	private UniformRef check(final String name) {
		int end = name.length();
		final int bracket = name.indexOf('[');
		final int dot = name.indexOf('.');
		if (bracket >= 0) {
			end = Math.min(end, bracket);
		}
		if (dot >= 0) {
			end = Math.min(end, dot);
		}
		final String member = name.substring(0, end);
		if (!this.allowed.contains(member)) {
			throw new IllegalArgumentException("the extras write " + name + " and did not declare " + member + " in names(): " + this.allowed);
		}
		return this.binder.ref(name);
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
