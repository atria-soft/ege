package org.atriasoft.ege.scenecheck;

import java.util.List;

import org.atriasoft.ege.render.ShapeGeometry;
import org.atriasoft.ege.render.ViewShapes;
import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.resource.ResourceColored3DObject;

/**
 * The shapes of the editors, as {@code ResourceColored3DObject} and {@link ViewShapes} both draw them: one case of the check of
 * {@link ViewShapesCheckCases} is written once against this and drawn through either (lot R4.6b of gale/doc/RENDER_R4_EDITORS.md).
 */
interface ShapePort {
	void draw(List<Vector3f> vertices, Color color, boolean updateDepthBuffer, boolean depthtest);

	void draw(List<Vector3f> vertices, Color color, Matrix4f transformationMatrix, boolean updateDepthBuffer, boolean depthtest);

	void drawLine(List<Vector3f> vertices, Color color, Matrix4f transformationMatrix, boolean updateDepthBuffer, boolean depthtest);

	void drawSphere(float radius, int lats, int longs, Matrix4f transformationMatrix, Color color);

	void drawCapsule(float radius, float size, int lats, int longs, Matrix4f transformationMatrix, Color color);

	void drawCone(float radius, float size, int lats, int longs, Matrix4f transformationMatrix, Color color);

	void drawCubeLine(Vector3f min, Vector3f max, Color color, Matrix4f transformationMatrix, boolean updateDepthBuffer, boolean depthtest);

	void drawCylinder(float radius, float size, int lats, int longs, Matrix4f transformationMatrix, Color color);

	void drawCylinder(float radius, float size, int lats, int longs, Matrix4f transformationMatrix, Color color, boolean updateDepthBuffer,
			boolean depthtest);

	void drawSquare(Vector3f size, Matrix4f transformationMatrix, Color color);

	void drawTriangle(Vector3f p1, Vector3f p2, Vector3f p3, Matrix4f transformationMatrix, Color color);

	void drawTriangles(List<Vector3f> vertex, List<Integer> indice, Matrix4f transformationMatrix, Color color);

	void drawTriangles(List<Vector3f> vertex, List<Integer> indice, Matrix4f transformationMatrix, Color color, Vector3f offset);

	/** Where the shapes of {@link #through} end: triangles or lines, in the space of their transformation. */
	interface Sink {
		void triangles(List<Vector3f> vertices, Color color, Matrix4f transformationMatrix, boolean updateDepthBuffer, boolean depthtest);

		void lines(List<Vector3f> vertices, Color color, Matrix4f transformationMatrix, boolean updateDepthBuffer, boolean depthtest);
	}

	/**
	 * The shapes built by {@link ShapeGeometry} (the geometry of the facade's object, bit for bit) and handed to a sink as a draw of
	 * triangles or of lines, as {@link ViewShapes} hands them to its renderer.
	 * @param sink where they go
	 * @return the port
	 */
	static ShapePort through(final Sink sink) {
		final Vector3f noOffset = new Vector3f(0.0f, 0.0f, 0.1f);
		return new ShapePort() {
			@Override
			public void draw(final List<Vector3f> vertices, final Color color, final boolean updateDepthBuffer, final boolean depthtest) {
				sink.triangles(vertices, color, Matrix4f.IDENTITY, updateDepthBuffer, depthtest);
			}

			@Override
			public void draw(final List<Vector3f> vertices, final Color color, final Matrix4f transformationMatrix,
					final boolean updateDepthBuffer, final boolean depthtest) {
				sink.triangles(vertices, color, transformationMatrix, updateDepthBuffer, depthtest);
			}

			@Override
			public void drawLine(final List<Vector3f> vertices, final Color color, final Matrix4f transformationMatrix,
					final boolean updateDepthBuffer, final boolean depthtest) {
				sink.lines(vertices, color, transformationMatrix, updateDepthBuffer, depthtest);
			}

			@Override
			public void drawSphere(final float radius, final int lats, final int longs, final Matrix4f transformationMatrix, final Color color) {
				sink.triangles(ShapeGeometry.sphere(radius, lats, longs), color, transformationMatrix, true, true);
			}

			@Override
			public void drawCapsule(final float radius, final float size, final int lats, final int longs, final Matrix4f transformationMatrix,
					final Color color) {
				sink.triangles(ShapeGeometry.capsule(radius, size, lats, longs), color, transformationMatrix, true, true);
			}

			@Override
			public void drawCone(final float radius, final float size, final int lats, final int longs, final Matrix4f transformationMatrix,
					final Color color) {
				sink.triangles(ShapeGeometry.cone(radius, size, longs), color, transformationMatrix, true, true);
			}

			@Override
			public void drawCubeLine(final Vector3f min, final Vector3f max, final Color color, final Matrix4f transformationMatrix,
					final boolean updateDepthBuffer, final boolean depthtest) {
				sink.lines(ShapeGeometry.cubeLine(min, max), color, transformationMatrix, updateDepthBuffer, depthtest);
			}

			@Override
			public void drawCylinder(final float radius, final float size, final int lats, final int longs, final Matrix4f transformationMatrix,
					final Color color) {
				sink.triangles(ShapeGeometry.cylinder(radius, size, longs), color, transformationMatrix, true, true);
			}

			@Override
			public void drawCylinder(final float radius, final float size, final int lats, final int longs, final Matrix4f transformationMatrix,
					final Color color, final boolean updateDepthBuffer, final boolean depthtest) {
				sink.triangles(ShapeGeometry.cylinder(radius, size, longs), color, transformationMatrix, updateDepthBuffer, depthtest);
			}

			@Override
			public void drawSquare(final Vector3f size, final Matrix4f transformationMatrix, final Color color) {
				sink.triangles(ShapeGeometry.square(size), color, transformationMatrix, true, true);
			}

			@Override
			public void drawTriangle(final Vector3f p1, final Vector3f p2, final Vector3f p3, final Matrix4f transformationMatrix,
					final Color color) {
				sink.triangles(ShapeGeometry.triangle(p1, p2, p3), color, transformationMatrix, true, true);
			}

			@Override
			public void drawTriangles(final List<Vector3f> vertex, final List<Integer> indice, final Matrix4f transformationMatrix,
					final Color color) {
				sink.triangles(ShapeGeometry.triangles(vertex, indice, noOffset), color, transformationMatrix, true, true);
			}

			@Override
			public void drawTriangles(final List<Vector3f> vertex, final List<Integer> indice, final Matrix4f transformationMatrix,
					final Color color, final Vector3f offset) {
				sink.triangles(ShapeGeometry.triangles(vertex, indice, offset), color, transformationMatrix, true, true);
			}
		};
	}

	/**
	 * The same shapes with no depth test and no depth write, in the order they are drawn: the ablation of the depth (nothing is
	 * left for a depth range to decide, so the two ways must draw the same pixels).
	 * @param inner where the shapes go
	 * @return the port
	 */
	static ShapePort untested(final ShapePort inner) {
		return ShapePort.through(new Sink() {
			@Override
			public void triangles(final List<Vector3f> vertices, final Color color, final Matrix4f transformationMatrix,
					final boolean updateDepthBuffer, final boolean depthtest) {
				inner.draw(vertices, color, transformationMatrix, false, false);
			}

			@Override
			public void lines(final List<Vector3f> vertices, final Color color, final Matrix4f transformationMatrix,
					final boolean updateDepthBuffer, final boolean depthtest) {
				inner.drawLine(vertices, color, transformationMatrix, false, false);
			}
		});
	}

	/** The facade's object. */
	static ShapePort of(final ResourceColored3DObject object) {
		return new ShapePort() {
			@Override
			public void draw(final List<Vector3f> vertices, final Color color, final boolean updateDepthBuffer, final boolean depthtest) {
				object.draw(vertices, color, updateDepthBuffer, depthtest);
			}

			@Override
			public void draw(final List<Vector3f> vertices, final Color color, final Matrix4f transformationMatrix,
					final boolean updateDepthBuffer, final boolean depthtest) {
				object.draw(vertices, color, transformationMatrix, updateDepthBuffer, depthtest);
			}

			@Override
			public void drawLine(final List<Vector3f> vertices, final Color color, final Matrix4f transformationMatrix,
					final boolean updateDepthBuffer, final boolean depthtest) {
				object.drawLine(vertices, color, transformationMatrix, updateDepthBuffer, depthtest);
			}

			@Override
			public void drawSphere(final float radius, final int lats, final int longs, final Matrix4f transformationMatrix, final Color color) {
				object.drawSphere(radius, lats, longs, transformationMatrix, color);
			}

			@Override
			public void drawCapsule(final float radius, final float size, final int lats, final int longs, final Matrix4f transformationMatrix,
					final Color color) {
				object.drawCapsule(radius, size, lats, longs, transformationMatrix, color);
			}

			@Override
			public void drawCone(final float radius, final float size, final int lats, final int longs, final Matrix4f transformationMatrix,
					final Color color) {
				object.drawCone(radius, size, lats, longs, transformationMatrix, color);
			}

			@Override
			public void drawCubeLine(final Vector3f min, final Vector3f max, final Color color, final Matrix4f transformationMatrix,
					final boolean updateDepthBuffer, final boolean depthtest) {
				object.drawCubeLine(min, max, color, transformationMatrix, updateDepthBuffer, depthtest);
			}

			@Override
			public void drawCylinder(final float radius, final float size, final int lats, final int longs, final Matrix4f transformationMatrix,
					final Color color) {
				object.drawCylinder(radius, size, lats, longs, transformationMatrix, color);
			}

			@Override
			public void drawCylinder(final float radius, final float size, final int lats, final int longs, final Matrix4f transformationMatrix,
					final Color color, final boolean updateDepthBuffer, final boolean depthtest) {
				object.drawCylinder(radius, size, lats, longs, transformationMatrix, color, updateDepthBuffer, depthtest);
			}

			@Override
			public void drawSquare(final Vector3f size, final Matrix4f transformationMatrix, final Color color) {
				object.drawSquare(size, transformationMatrix, color);
			}

			@Override
			public void drawTriangle(final Vector3f p1, final Vector3f p2, final Vector3f p3, final Matrix4f transformationMatrix,
					final Color color) {
				object.drawTriangle(p1, p2, p3, transformationMatrix, color);
			}

			@Override
			public void drawTriangles(final List<Vector3f> vertex, final List<Integer> indice, final Matrix4f transformationMatrix,
					final Color color) {
				object.drawTriangles(vertex, indice, transformationMatrix, color);
			}

			@Override
			public void drawTriangles(final List<Vector3f> vertex, final List<Integer> indice, final Matrix4f transformationMatrix,
					final Color color, final Vector3f offset) {
				object.drawTriangles(vertex, indice, transformationMatrix, color, offset);
			}
		};
	}

	/** The shapes of the view. */
	static ShapePort of(final ViewShapes shapes) {
		return new ShapePort() {
			@Override
			public void draw(final List<Vector3f> vertices, final Color color, final boolean updateDepthBuffer, final boolean depthtest) {
				shapes.draw(vertices, color, updateDepthBuffer, depthtest);
			}

			@Override
			public void draw(final List<Vector3f> vertices, final Color color, final Matrix4f transformationMatrix,
					final boolean updateDepthBuffer, final boolean depthtest) {
				shapes.draw(vertices, color, transformationMatrix, updateDepthBuffer, depthtest);
			}

			@Override
			public void drawLine(final List<Vector3f> vertices, final Color color, final Matrix4f transformationMatrix,
					final boolean updateDepthBuffer, final boolean depthtest) {
				shapes.drawLine(vertices, color, transformationMatrix, updateDepthBuffer, depthtest);
			}

			@Override
			public void drawSphere(final float radius, final int lats, final int longs, final Matrix4f transformationMatrix, final Color color) {
				shapes.drawSphere(radius, lats, longs, transformationMatrix, color);
			}

			@Override
			public void drawCapsule(final float radius, final float size, final int lats, final int longs, final Matrix4f transformationMatrix,
					final Color color) {
				shapes.drawCapsule(radius, size, lats, longs, transformationMatrix, color);
			}

			@Override
			public void drawCone(final float radius, final float size, final int lats, final int longs, final Matrix4f transformationMatrix,
					final Color color) {
				shapes.drawCone(radius, size, lats, longs, transformationMatrix, color);
			}

			@Override
			public void drawCubeLine(final Vector3f min, final Vector3f max, final Color color, final Matrix4f transformationMatrix,
					final boolean updateDepthBuffer, final boolean depthtest) {
				shapes.drawCubeLine(min, max, color, transformationMatrix, updateDepthBuffer, depthtest);
			}

			@Override
			public void drawCylinder(final float radius, final float size, final int lats, final int longs, final Matrix4f transformationMatrix,
					final Color color) {
				shapes.drawCylinder(radius, size, lats, longs, transformationMatrix, color);
			}

			@Override
			public void drawCylinder(final float radius, final float size, final int lats, final int longs, final Matrix4f transformationMatrix,
					final Color color, final boolean updateDepthBuffer, final boolean depthtest) {
				shapes.drawCylinder(radius, size, lats, longs, transformationMatrix, color, updateDepthBuffer, depthtest);
			}

			@Override
			public void drawSquare(final Vector3f size, final Matrix4f transformationMatrix, final Color color) {
				shapes.drawSquare(size, transformationMatrix, color);
			}

			@Override
			public void drawTriangle(final Vector3f p1, final Vector3f p2, final Vector3f p3, final Matrix4f transformationMatrix,
					final Color color) {
				shapes.drawTriangle(p1, p2, p3, transformationMatrix, color);
			}

			@Override
			public void drawTriangles(final List<Vector3f> vertex, final List<Integer> indice, final Matrix4f transformationMatrix,
					final Color color) {
				shapes.drawTriangles(vertex, indice, transformationMatrix, color);
			}

			@Override
			public void drawTriangles(final List<Vector3f> vertex, final List<Integer> indice, final Matrix4f transformationMatrix,
					final Color color, final Vector3f offset) {
				shapes.drawTriangles(vertex, indice, transformationMatrix, color, offset);
			}
		};
	}

	/**
	 * The same shapes moved by {@code lift}, whatever their transformation: the ablation of the contact class (the shapes drawn
	 * an epsilon nearer to the camera, so that no depth tie with the terrain is left for a rounding to decide). The draw that has no
	 * transformation is given one.
	 * @param inner where the shapes go
	 * @param lift the move, in the world
	 * @return the lifted port
	 */
	static ShapePort lifted(final ShapePort inner, final Vector3f lift) {
		final Matrix4f move = Matrix4f.createMatrixTranslate(lift);
		return new ShapePort() {
			private Matrix4f of(final Matrix4f transformationMatrix) {
				return transformationMatrix == null ? move : move.multiply(transformationMatrix);
			}

			@Override
			public void draw(final List<Vector3f> vertices, final Color color, final boolean updateDepthBuffer, final boolean depthtest) {
				inner.draw(vertices, color, move, updateDepthBuffer, depthtest);
			}

			@Override
			public void draw(final List<Vector3f> vertices, final Color color, final Matrix4f transformationMatrix,
					final boolean updateDepthBuffer, final boolean depthtest) {
				inner.draw(vertices, color, of(transformationMatrix), updateDepthBuffer, depthtest);
			}

			@Override
			public void drawLine(final List<Vector3f> vertices, final Color color, final Matrix4f transformationMatrix,
					final boolean updateDepthBuffer, final boolean depthtest) {
				inner.drawLine(vertices, color, of(transformationMatrix), updateDepthBuffer, depthtest);
			}

			@Override
			public void drawSphere(final float radius, final int lats, final int longs, final Matrix4f transformationMatrix, final Color color) {
				inner.drawSphere(radius, lats, longs, of(transformationMatrix), color);
			}

			@Override
			public void drawCapsule(final float radius, final float size, final int lats, final int longs, final Matrix4f transformationMatrix,
					final Color color) {
				inner.drawCapsule(radius, size, lats, longs, of(transformationMatrix), color);
			}

			@Override
			public void drawCone(final float radius, final float size, final int lats, final int longs, final Matrix4f transformationMatrix,
					final Color color) {
				inner.drawCone(radius, size, lats, longs, of(transformationMatrix), color);
			}

			@Override
			public void drawCubeLine(final Vector3f min, final Vector3f max, final Color color, final Matrix4f transformationMatrix,
					final boolean updateDepthBuffer, final boolean depthtest) {
				inner.drawCubeLine(min, max, color, of(transformationMatrix), updateDepthBuffer, depthtest);
			}

			@Override
			public void drawCylinder(final float radius, final float size, final int lats, final int longs, final Matrix4f transformationMatrix,
					final Color color) {
				inner.drawCylinder(radius, size, lats, longs, of(transformationMatrix), color);
			}

			@Override
			public void drawCylinder(final float radius, final float size, final int lats, final int longs, final Matrix4f transformationMatrix,
					final Color color, final boolean updateDepthBuffer, final boolean depthtest) {
				inner.drawCylinder(radius, size, lats, longs, of(transformationMatrix), color, updateDepthBuffer, depthtest);
			}

			@Override
			public void drawSquare(final Vector3f size, final Matrix4f transformationMatrix, final Color color) {
				inner.drawSquare(size, of(transformationMatrix), color);
			}

			@Override
			public void drawTriangle(final Vector3f p1, final Vector3f p2, final Vector3f p3, final Matrix4f transformationMatrix,
					final Color color) {
				inner.drawTriangle(p1, p2, p3, of(transformationMatrix), color);
			}

			@Override
			public void drawTriangles(final List<Vector3f> vertex, final List<Integer> indice, final Matrix4f transformationMatrix,
					final Color color) {
				inner.drawTriangles(vertex, indice, of(transformationMatrix), color);
			}

			@Override
			public void drawTriangles(final List<Vector3f> vertex, final List<Integer> indice, final Matrix4f transformationMatrix,
					final Color color, final Vector3f offset) {
				inner.drawTriangles(vertex, indice, of(transformationMatrix), color, offset);
			}
		};
	}
}
