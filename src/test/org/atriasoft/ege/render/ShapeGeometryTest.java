package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.atriasoft.etk.math.Vector3f;
import org.junit.jupiter.api.Test;

/**
 * The geometry of {@link ShapeGeometry} (lot R4.6b of gale/doc/RENDER_R4_EDITORS.md section 2.1), which has no GPU to need: the
 * vertex counts of each shape for the counts the editors use and a few more, the well-known vertices of the small ones, the
 * bounds of the others, the odd behaviors that are kept on purpose (the cone ignores its latitudes, a capsule is cut in an even
 * number of latitudes, the triangles of a mesh are lifted by 0.1 along z, a trailing index is left out) and the determinism (the
 * same call gives the same bits). The bit-for-bit comparison with gale's {@code ResourceColored3DObject} was made while that class
 * existed (R4.6b); it went with it.
 */
class ShapeGeometryTest {
	private static final float EPSILON = 1e-4f;
	private static final float[] RADII = { 0.37f, 1.0f, 12.5f };
	private static final float[] SIZES = { 0.0f, 0.61f, 4.0f };
	private static final int[] LATS = { 1, 2, 3, 7, 8, 16 };
	private static final int[] LONGS = { 1, 3, 8, 12, 16, 33 };

	/** Same count and same bits, in order. */
	private static void assertSameBits(final List<Vector3f> expected, final List<Vector3f> actual, final String what) {
		assertEquals(expected.size(), actual.size(), what + ": count");
		for (int i = 0; i < expected.size(); i++) {
			assertEquals(Float.floatToRawIntBits(expected.get(i).x()), Float.floatToRawIntBits(actual.get(i).x()), what + " x of " + i);
			assertEquals(Float.floatToRawIntBits(expected.get(i).y()), Float.floatToRawIntBits(actual.get(i).y()), what + " y of " + i);
			assertEquals(Float.floatToRawIntBits(expected.get(i).z()), Float.floatToRawIntBits(actual.get(i).z()), what + " z of " + i);
		}
	}

	private static void assertAt(final Vector3f expected, final Vector3f actual, final String what) {
		assertEquals(expected.x(), actual.x(), ShapeGeometryTest.EPSILON, what + " x");
		assertEquals(expected.y(), actual.y(), ShapeGeometryTest.EPSILON, what + " y");
		assertEquals(expected.z(), actual.z(), ShapeGeometryTest.EPSILON, what + " z");
	}

	private static float lengthXY(final Vector3f vertex) {
		return (float) Math.hypot(vertex.x(), vertex.y());
	}

	@Test
	void aSphereHasSixVerticesPerSectorOfEachBandAndStaysOnItsRadius() {
		for (final float radius : ShapeGeometryTest.RADII) {
			for (final int lats : ShapeGeometryTest.LATS) {
				for (final int longs : ShapeGeometryTest.LONGS) {
					final List<Vector3f> sphere = ShapeGeometry.sphere(radius, lats, longs);
					final String what = "sphere " + radius + " " + lats + " " + longs;
					assertEquals(6 * (lats + 1) * longs, sphere.size(), what + ": count");
					for (final Vector3f vertex : sphere) {
						final float norm = (float) Math.sqrt(vertex.x() * vertex.x() + vertex.y() * vertex.y() + vertex.z() * vertex.z());
						assertEquals(radius, norm, radius * ShapeGeometryTest.EPSILON, what + ": on the sphere");
					}
					ShapeGeometryTest.assertSameBits(sphere, ShapeGeometry.sphere(radius, lats, longs), what + ": determinism");
				}
			}
		}
	}

	@Test
	void theFirstBandOfASphereStartsAtTheSouthPole() {
		// 2 bands of 4 sectors: the first triangle of the first band has its first corner at the pole, below the origin
		final List<Vector3f> sphere = ShapeGeometry.sphere(2.0f, 2, 4);
		ShapeGeometryTest.assertAt(new Vector3f(0, 0, -2), sphere.get(0), "first corner");
		ShapeGeometryTest.assertAt(new Vector3f(0, 0, -2), sphere.get(1), "second corner (the same pole)");
		assertEquals(0, ShapeGeometryTest.lengthXY(sphere.get(0)), ShapeGeometryTest.EPSILON);
	}

	@Test
	void aCapsuleHasItsTwoHalfSpheresAndItsCylinderAndStaysInItsLength() {
		for (final float radius : ShapeGeometryTest.RADII) {
			for (final float size : ShapeGeometryTest.SIZES) {
				for (final int lats : ShapeGeometryTest.LATS) {
					if (lats < 2) {
						continue;
					}
					for (final int longs : ShapeGeometryTest.LONGS) {
						final List<Vector3f> capsule = ShapeGeometry.capsule(radius, size, lats, longs);
						final String what = "capsule " + radius + " " + size + " " + lats + " " + longs;
						final int evenLats = lats / 2 * 2;
						// the half spheres: evenLats / 2 bands up and evenLats / 2 + 1 down, the side: one quad per sector
						assertEquals(6 * longs * (evenLats + 2), capsule.size(), what + ": count");
						final float half = size * 0.5f + radius;
						for (final Vector3f vertex : capsule) {
							assertTrue(Math.abs(vertex.z()) <= half * (1 + ShapeGeometryTest.EPSILON), what + ": inside the length, z " + vertex.z());
							assertTrue(ShapeGeometryTest.lengthXY(vertex) <= radius * (1 + ShapeGeometryTest.EPSILON), what + ": inside the radius");
						}
						ShapeGeometryTest.assertSameBits(capsule, ShapeGeometry.capsule(radius, size, lats, longs), what + ": determinism");
					}
				}
			}
		}
	}

	@Test
	void aCapsuleOfLessThanTwoLatitudesIsRefusedNotMadeOfNaN() {
		for (final int lats : new int[] { Integer.MIN_VALUE, -2, 0, 1 }) {
			final IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, () -> ShapeGeometry.capsule(1.0f, 2.0f, lats, 8),
					"lats " + lats);
			assertTrue(refused.getMessage().contains("at least 2 bands of latitude"), refused.getMessage());
		}
	}

	@Test
	void aCapsuleIsCutInAnEvenNumberOfLatitudes() {
		for (final int longs : ShapeGeometryTest.LONGS) {
			assertEquals(ShapeGeometry.capsule(1.0f, 2.0f, 6, longs).size(), ShapeGeometry.capsule(1.0f, 2.0f, 7, longs).size(), "7 is cut to 6");
			ShapeGeometryTest.assertSameBits(ShapeGeometry.capsule(1.0f, 2.0f, 6, longs), ShapeGeometry.capsule(1.0f, 2.0f, 7, longs), "7 is 6");
		}
	}

	@Test
	void aConeHasItsTipBelowItsBaseAndSixVerticesPerSector() {
		for (final float radius : ShapeGeometryTest.RADII) {
			for (final float size : ShapeGeometryTest.SIZES) {
				for (final int longs : ShapeGeometryTest.LONGS) {
					final List<Vector3f> cone = ShapeGeometry.cone(radius, size, longs);
					final String what = "cone " + radius + " " + size + " " + longs;
					assertEquals(6 * longs, cone.size(), what + ": count (three for the side, three for the base, per sector)");
					for (int i = 0; i < longs; i++) {
						// the side: the tip, then two corners of the base circle
						ShapeGeometryTest.assertAt(new Vector3f(0, 0, -size / 2), cone.get(3 * i), what + ": tip");
						assertEquals(size / 2, cone.get(3 * i + 1).z(), ShapeGeometryTest.EPSILON, what + ": base");
						assertEquals(radius, ShapeGeometryTest.lengthXY(cone.get(3 * i + 1)), radius * ShapeGeometryTest.EPSILON, what + ": rim");
						// the base: the centre of the disc, then two corners of the rim
						ShapeGeometryTest.assertAt(new Vector3f(0, 0, size / 2), cone.get(3 * longs + 3 * i), what + ": centre of the base");
					}
					ShapeGeometryTest.assertSameBits(cone, ShapeGeometry.cone(radius, size, longs), what + ": determinism");
				}
			}
		}
	}

	@Test
	void aCylinderHasItsTwoDiscsAndItsSide() {
		for (final float radius : ShapeGeometryTest.RADII) {
			for (final float size : ShapeGeometryTest.SIZES) {
				for (final int longs : ShapeGeometryTest.LONGS) {
					final List<Vector3f> cylinder = ShapeGeometry.cylinder(radius, size, longs);
					final String what = "cylinder " + radius + " " + size + " " + longs;
					assertEquals(12 * longs, cylinder.size(), what + ": count (3 for the top, 6 for the side, 3 for the bottom, per sector)");
					for (int i = 0; i < longs; i++) {
						ShapeGeometryTest.assertAt(new Vector3f(0, 0, size * 0.5f), cylinder.get(3 * i), what + ": centre of the top");
						ShapeGeometryTest.assertAt(new Vector3f(0, 0, -size * 0.5f), cylinder.get(9 * longs + 3 * i), what + ": centre of the bottom");
					}
					for (final Vector3f vertex : cylinder) {
						assertTrue(Math.abs(vertex.z()) <= size * 0.5f + ShapeGeometryTest.EPSILON, what + ": inside the length");
						assertTrue(ShapeGeometryTest.lengthXY(vertex) <= radius * (1 + ShapeGeometryTest.EPSILON), what + ": inside the radius");
					}
					ShapeGeometryTest.assertSameBits(cylinder, ShapeGeometry.cylinder(radius, size, longs), what + ": determinism");
				}
			}
		}
	}

	@Test
	void aBoxInLinesIsTwelveEdgesBetweenTheCornersOfTheBox() {
		final Vector3f[][] boxes = { { new Vector3f(-1, -2, -3), new Vector3f(4, 5, 6) }, { new Vector3f(0, 0, 0), new Vector3f(0.1f, 0.2f, 0.3f) },
				{ new Vector3f(2, 2, 2), new Vector3f(2, 2, 2) } };
		for (final Vector3f[] box : boxes) {
			final List<Vector3f> lines = ShapeGeometry.cubeLine(box[0], box[1]);
			assertEquals(24, lines.size(), "twelve edges, a pair of vertices each");
			final Set<String> corners = new HashSet<>();
			for (final Vector3f vertex : lines) {
				assertTrue(vertex.x() == box[0].x() || vertex.x() == box[1].x(), "x is a side of the box");
				assertTrue(vertex.y() == box[0].y() || vertex.y() == box[1].y(), "y is a side of the box");
				assertTrue(vertex.z() == box[0].z() || vertex.z() == box[1].z(), "z is a side of the box");
				corners.add(vertex.x() + " " + vertex.y() + " " + vertex.z());
			}
			assertEquals(box[0].equals(box[1]) ? 1 : 8, corners.size(), "every corner is an end of an edge");
			// an edge goes along one axis only
			for (int i = 0; i < lines.size(); i += 2) {
				final Vector3f a = lines.get(i);
				final Vector3f b = lines.get(i + 1);
				final int differing = (a.x() != b.x() ? 1 : 0) + (a.y() != b.y() ? 1 : 0) + (a.z() != b.z() ? 1 : 0);
				assertTrue(differing <= 1, "an edge along one axis: " + a + " " + b);
			}
			ShapeGeometryTest.assertSameBits(lines, ShapeGeometry.cubeLine(box[0], box[1]), "determinism");
		}
		final List<Vector3f> lines = ShapeGeometry.cubeLine(new Vector3f(-1, -2, -3), new Vector3f(4, 5, 6));
		assertEquals(new Vector3f(-1, -2, -3), lines.get(0), "the first edge starts at the smallest corner");
		assertEquals(new Vector3f(4, -2, -3), lines.get(1), "and goes along x");
	}

	@Test
	void aSquareIsTwelveTrianglesOverTheEightCornersOfTheBox() {
		final Vector3f[] sizes = { new Vector3f(1, 1, 1), new Vector3f(0.5f, 2.5f, 0.125f), new Vector3f(10, 0, 3) };
		for (final Vector3f size : sizes) {
			final List<Vector3f> square = ShapeGeometry.square(size);
			assertEquals(36, square.size());
			for (final Vector3f vertex : square) {
				assertEquals(size.x(), Math.abs(vertex.x()), "x is a half size");
				assertEquals(size.y(), Math.abs(vertex.y()), "y is a half size");
				assertEquals(size.z(), Math.abs(vertex.z()), "z is a half size");
			}
			assertEquals(new Vector3f(size.x(), size.y(), size.z()), square.get(0), "the first corner");
			assertEquals(new Vector3f(-size.x(), size.y(), size.z()), square.get(1), "the second corner");
			assertEquals(new Vector3f(size.x(), -size.y(), size.z()), square.get(2), "the third corner");
			ShapeGeometryTest.assertSameBits(square, ShapeGeometry.square(size), "determinism");
		}
	}

	@Test
	void aTriangleIsItsThreeCornersInOrder() {
		final Vector3f p1 = new Vector3f(0, 0, 0);
		final Vector3f p2 = new Vector3f(1.25f, 0.5f, -3);
		final Vector3f p3 = new Vector3f(-2, 7, 0.001f);
		assertEquals(List.of(p1, p2, p3), ShapeGeometry.triangle(p1, p2, p3));
	}

	@Test
	void theTrianglesOfAMeshAreLiftedByATenthAlongZInTheEditorsAndByTheOffsetOtherwise() {
		final List<Vector3f> corners = List.of(new Vector3f(0, 0, 0), new Vector3f(1, 0, 0), new Vector3f(1, 1, 0.5f), new Vector3f(0, 1, 0.25f),
				new Vector3f(3, 3, 3));
		// 7 indices: the seventh does not make a triangle and is left out
		final List<Integer> indices = List.of(0, 1, 2, 0, 2, 3, 4);
		final List<Vector3f> lifted = ShapeGeometry.triangles(corners, indices, new Vector3f(0.0f, 0.0f, 0.1f));
		assertEquals(6, lifted.size(), "two triangles");
		assertEquals(0.1f, lifted.get(0).z(), "lifted along z, the horizontal of the editors");
		assertEquals(new Vector3f(1, 1, 0.5f + 0.1f), lifted.get(2));
		assertEquals(new Vector3f(0, 1, 0.25f + 0.1f), lifted.get(5));
		final Vector3f offset = new Vector3f(-0.5f, 0.25f, 2.0f);
		final List<Vector3f> moved = ShapeGeometry.triangles(corners, indices, offset);
		assertEquals(6, moved.size());
		assertEquals(new Vector3f(0.5f, 0.25f, 2.0f), moved.get(1));
		assertFalse(moved.isEmpty());
		assertTrue(ShapeGeometry.triangles(corners, List.of(0, 1), offset).isEmpty(), "two indices make no triangle");
	}
}
