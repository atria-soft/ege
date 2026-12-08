package org.atriasoft.ege.render;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.List;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.resource.ResourceColored3DObject;

import sun.reflect.ReflectionFactory;

/**
 * The facade's coloured 3D object with its three drawing methods replaced by a log: what every {@code drawX} of
 * {@code ResourceColored3DObject} asks of the facade (the vertices it builds, the colour, the transformation, the two flags) is
 * kept without a context of gale. Every shape of the class ends in {@code draw} or {@code drawLine}, which this class overrides.
 * It is made without running a constructor (the one of the object loads a program through the resources of gale). Tests only,
 * for as long as {@code ResourceColored3DObject} exists (lot R4.6h).
 */
final class Colored3DObjectCapture extends ResourceColored3DObject {
	/**
	 * One draw the object asked of the facade.
	 * @param line whether it is {@code GL_LINES} (pairs of vertices), else triangles
	 * @param vertices the vertices
	 * @param color the colour, null for none (never)
	 * @param transform the transformation; {@link Matrix4f#IDENTITY} for the draw that has none
	 * @param updateDepthBuffer whether the depth is written
	 * @param depthtest whether the depth test applies
	 */
	record Draw(boolean line, List<Vector3f> vertices, Color color, Matrix4f transform, boolean updateDepthBuffer, boolean depthtest) {
	}

	/** What was asked, in order. */
	List<Draw> draws;

	private Colored3DObjectCapture() {
		super();
	}

	/**
	 * A capture, made without a constructor.
	 * @return a capture
	 */
	static Colored3DObjectCapture make() {
		try {
			final Constructor<Object> objectConstructor = Object.class.getDeclaredConstructor();
			final Constructor<?> withoutSuper = ReflectionFactory.getReflectionFactory()
					.newConstructorForSerialization(Colored3DObjectCapture.class, objectConstructor);
			final Colored3DObjectCapture made = (Colored3DObjectCapture) withoutSuper.newInstance();
			made.draws = new ArrayList<>();
			return made;
		} catch (final ReflectiveOperationException e) {
			throw new IllegalStateException("cannot make the capture of the coloured 3D object", e);
		}
	}

	@Override
	public void draw(final List<Vector3f> vertices, final Color color, final boolean updateDepthBuffer, final boolean depthtest) {
		this.draws.add(new Draw(false, new ArrayList<>(vertices), color, Matrix4f.IDENTITY, updateDepthBuffer, depthtest));
	}

	@Override
	public void draw(final List<Vector3f> vertices, final Color color, final Matrix4f transformationMatrix, final boolean updateDepthBuffer,
			final boolean depthtest) {
		this.draws.add(new Draw(false, new ArrayList<>(vertices), color, transformationMatrix, updateDepthBuffer, depthtest));
	}

	@Override
	public void drawLine(final List<Vector3f> vertices, final Color color, final Matrix4f transformationMatrix, final boolean updateDepthBuffer,
			final boolean depthtest) {
		this.draws.add(new Draw(true, new ArrayList<>(vertices), color, transformationMatrix, updateDepthBuffer, depthtest));
	}

	/**
	 * The only draw of a call.
	 * @return the draw
	 */
	Draw only() {
		if (this.draws.size() != 1) {
			throw new IllegalStateException(this.draws.size() + " draws, 1 expected");
		}
		return this.draws.get(0);
	}
}
