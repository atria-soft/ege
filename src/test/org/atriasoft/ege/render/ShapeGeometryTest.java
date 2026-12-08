package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector3f;
import org.junit.jupiter.api.Test;

/**
 * The geometry of {@link ShapeGeometry} against the one {@code ResourceColored3DObject} of gale builds (lot R4.6b of
 * gale/doc/RENDER_R4_EDITORS.md section 2.1): the same vertices, bit for bit, in the same order, for each shape and for the
 * counts the editors use and a few more, and the same flags and transformation reach the draw. The facade's object is not drawn
 * (no context of gale): its three drawing methods are replaced by a log ({@link Colored3DObjectCapture}).
 */
class ShapeGeometryTest {
	private static final Color COLOR = new Color(0.25f, 0.5f, 0.75f, 0.5f);
	private static final Matrix4f PLACE = Matrix4f.createMatrixTranslate(new Vector3f(1.5f, -2.25f, 3.0f));
	private static final float[] RADII = { 0.37f, 1.0f, 12.5f };
	private static final float[] SIZES = { 0.0f, 0.61f, 4.0f };
	private static final int[] LATS = { 1, 2, 3, 7, 8, 16 };
	private static final int[] LONGS = { 1, 3, 8, 12, 16, 33 };

	/** Same count and same bits, in order. */
	private static void assertSameVertices(final List<Vector3f> expected, final List<Vector3f> actual, final String what) {
		assertEquals(expected.size(), actual.size(), what + ": count");
		for (int i = 0; i < expected.size(); i++) {
			final Vector3f e = expected.get(i);
			final Vector3f a = actual.get(i);
			assertEquals(Float.floatToRawIntBits(e.x()), Float.floatToRawIntBits(a.x()), what + " x of " + i);
			assertEquals(Float.floatToRawIntBits(e.y()), Float.floatToRawIntBits(a.y()), what + " y of " + i);
			assertEquals(Float.floatToRawIntBits(e.z()), Float.floatToRawIntBits(a.z()), what + " z of " + i);
		}
	}

	private static void assertSameDraw(final Colored3DObjectCapture.Draw draw, final List<Vector3f> vertices, final boolean line,
			final boolean updateDepthBuffer, final boolean depthtest, final String what) {
		ShapeGeometryTest.assertSameVertices(draw.vertices(), vertices, what);
		assertEquals(line, draw.line(), what + ": topology");
		assertEquals(updateDepthBuffer, draw.updateDepthBuffer(), what + ": depth write");
		assertEquals(depthtest, draw.depthtest(), what + ": depth test");
		assertFalse(vertices.isEmpty(), what + ": a shape has vertices");
	}

	@Test
	void aSphereHasTheVerticesOfTheFacadesObject() {
		for (final float radius : ShapeGeometryTest.RADII) {
			for (final int lats : ShapeGeometryTest.LATS) {
				for (final int longs : ShapeGeometryTest.LONGS) {
					final Colored3DObjectCapture capture = Colored3DObjectCapture.make();
					capture.drawSphere(radius, lats, longs, ShapeGeometryTest.PLACE, ShapeGeometryTest.COLOR);
					ShapeGeometryTest.assertSameDraw(capture.only(), ShapeGeometry.sphere(radius, lats, longs), false, true, true,
							"sphere " + radius + " " + lats + " " + longs);
					assertEquals(ShapeGeometryTest.PLACE, capture.only().transform());
				}
			}
		}
	}

	@Test
	void aCapsuleHasTheVerticesOfTheFacadesObject() {
		for (final float radius : ShapeGeometryTest.RADII) {
			for (final float size : ShapeGeometryTest.SIZES) {
				for (final int lats : ShapeGeometryTest.LATS) {
					for (final int longs : ShapeGeometryTest.LONGS) {
						final Colored3DObjectCapture capture = Colored3DObjectCapture.make();
						capture.drawCapsule(radius, size, lats, longs, ShapeGeometryTest.PLACE, ShapeGeometryTest.COLOR);
						ShapeGeometryTest.assertSameDraw(capture.only(), ShapeGeometry.capsule(radius, size, lats, longs), false, true, true,
								"capsule " + radius + " " + size + " " + lats + " " + longs);
					}
				}
			}
		}
	}

	@Test
	void aConeHasTheVerticesOfTheFacadesObjectWhateverItsLatitudes() {
		for (final float radius : ShapeGeometryTest.RADII) {
			for (final float size : ShapeGeometryTest.SIZES) {
				for (final int longs : ShapeGeometryTest.LONGS) {
					final Colored3DObjectCapture capture = Colored3DObjectCapture.make();
					capture.drawCone(radius, size, 99, longs, ShapeGeometryTest.PLACE, ShapeGeometryTest.COLOR);
					ShapeGeometryTest.assertSameDraw(capture.only(), ShapeGeometry.cone(radius, size, longs), false, true, true,
							"cone " + radius + " " + size + " " + longs);
				}
			}
		}
	}

	@Test
	void aCylinderHasTheVerticesOfTheFacadesObjectAndItsFlags() {
		for (final float radius : ShapeGeometryTest.RADII) {
			for (final float size : ShapeGeometryTest.SIZES) {
				for (final int longs : ShapeGeometryTest.LONGS) {
					final Colored3DObjectCapture capture = Colored3DObjectCapture.make();
					capture.drawCylinder(radius, size, 99, longs, ShapeGeometryTest.PLACE, ShapeGeometryTest.COLOR);
					capture.drawCylinder(radius, size, 99, longs, ShapeGeometryTest.PLACE, ShapeGeometryTest.COLOR, false, true);
					capture.drawCylinder(radius, size, 99, longs, ShapeGeometryTest.PLACE, ShapeGeometryTest.COLOR, true, false);
					assertEquals(3, capture.draws.size());
					final List<Vector3f> expected = ShapeGeometry.cylinder(radius, size, longs);
					final String what = "cylinder " + radius + " " + size + " " + longs;
					ShapeGeometryTest.assertSameDraw(capture.draws.get(0), expected, false, true, true, what);
					ShapeGeometryTest.assertSameDraw(capture.draws.get(1), expected, false, false, true, what + " unwritten");
					ShapeGeometryTest.assertSameDraw(capture.draws.get(2), expected, false, true, false, what + " untested");
				}
			}
		}
	}

	@Test
	void aBoxInLinesHasTheSegmentsOfTheFacadesObject() {
		final Vector3f[][] boxes = { { new Vector3f(-1, -2, -3), new Vector3f(4, 5, 6) }, { new Vector3f(0, 0, 0), new Vector3f(0.1f, 0.2f, 0.3f) },
				{ new Vector3f(2, 2, 2), new Vector3f(2, 2, 2) } };
		for (final Vector3f[] box : boxes) {
			final Colored3DObjectCapture capture = Colored3DObjectCapture.make();
			capture.drawCubeLine(box[0], box[1], ShapeGeometryTest.COLOR, ShapeGeometryTest.PLACE, false, true);
			ShapeGeometryTest.assertSameDraw(capture.only(), ShapeGeometry.cubeLine(box[0], box[1]), true, false, true, "cube line");
			assertEquals(24, capture.only().vertices().size(), "twelve edges, a pair of vertices each");
		}
	}

	@Test
	void aSquareAndATriangleHaveTheVerticesOfTheFacadesObject() {
		final Vector3f[] sizes = { new Vector3f(1, 1, 1), new Vector3f(0.5f, 2.5f, 0.125f), new Vector3f(10, 0, 3) };
		for (final Vector3f size : sizes) {
			final Colored3DObjectCapture capture = Colored3DObjectCapture.make();
			capture.drawSquare(size, ShapeGeometryTest.PLACE, ShapeGeometryTest.COLOR);
			ShapeGeometryTest.assertSameDraw(capture.only(), ShapeGeometry.square(size), false, true, true, "square " + size);
			assertEquals(36, capture.only().vertices().size());
		}
		final Vector3f p1 = new Vector3f(0, 0, 0);
		final Vector3f p2 = new Vector3f(1.25f, 0.5f, -3);
		final Vector3f p3 = new Vector3f(-2, 7, 0.001f);
		final Colored3DObjectCapture capture = Colored3DObjectCapture.make();
		capture.drawTriangle(p1, p2, p3, ShapeGeometryTest.PLACE, ShapeGeometryTest.COLOR);
		ShapeGeometryTest.assertSameDraw(capture.only(), ShapeGeometry.triangle(p1, p2, p3), false, true, true, "triangle");
	}

	@Test
	void theTrianglesOfAMeshAreLiftedByATenthAlongZAsTheFacadesObjectDoes() {
		final List<Vector3f> corners = List.of(new Vector3f(0, 0, 0), new Vector3f(1, 0, 0), new Vector3f(1, 1, 0.5f), new Vector3f(0, 1, 0.25f),
				new Vector3f(3, 3, 3));
		// 7 indices: the seventh does not make a triangle and is left out
		final List<Integer> indices = List.of(0, 1, 2, 0, 2, 3, 4);
		final Colored3DObjectCapture capture = Colored3DObjectCapture.make();
		capture.drawTriangles(corners, indices, ShapeGeometryTest.PLACE, ShapeGeometryTest.COLOR);
		final Vector3f offset = new Vector3f(-0.5f, 0.25f, 2.0f);
		capture.drawTriangles(corners, indices, ShapeGeometryTest.PLACE, ShapeGeometryTest.COLOR, offset);
		assertEquals(2, capture.draws.size());
		ShapeGeometryTest.assertSameDraw(capture.draws.get(0), ShapeGeometry.triangles(corners, indices, new Vector3f(0.0f, 0.0f, 0.1f)), false,
				true, true, "triangles");
		ShapeGeometryTest.assertSameDraw(capture.draws.get(1), ShapeGeometry.triangles(corners, indices, offset), false, true, true,
				"triangles with an offset");
		assertEquals(6, capture.draws.get(0).vertices().size());
		assertEquals(0.1f, capture.draws.get(0).vertices().get(0).z(), "lifted along z, the horizontal of the editors");
	}

	@Test
	void theDrawsOfTheFacadesObjectKeepTheirFlagsAndTheirTransformation() {
		final List<Vector3f> triangle = ShapeGeometry.triangle(new Vector3f(0, 0, 0), new Vector3f(1, 0, 0), new Vector3f(0, 1, 0));
		final Colored3DObjectCapture capture = Colored3DObjectCapture.make();
		capture.draw(triangle, ShapeGeometryTest.COLOR, true, false);
		capture.draw(triangle, ShapeGeometryTest.COLOR, ShapeGeometryTest.PLACE, false, true);
		capture.drawLine(triangle, ShapeGeometryTest.COLOR, ShapeGeometryTest.PLACE, false, true);
		assertEquals(Matrix4f.IDENTITY, capture.draws.get(0).transform(), "the draw without a matrix is placed by none");
		assertTrue(capture.draws.get(0).updateDepthBuffer());
		assertFalse(capture.draws.get(0).depthtest());
		assertEquals(ShapeGeometryTest.PLACE, capture.draws.get(1).transform());
		assertTrue(capture.draws.get(2).line());
		assertNotNull(capture.draws.get(2).color());
	}
}
