package org.atriasoft.ege.render;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.etk.math.Vector3f;

/**
 * The corners of the shapes of {@link ViewShapes} (lot R4.6b of gale/doc/RENDER_R4_EDITORS.md): spheres, capsules, cones,
 * cylinders, boxes in lines, squares and triangles, without a GPU. It is the geometry of the {@code ResourceColored3DObject} that
 * gale had, copied as it is, arithmetic included (the order of the float operations, the angle of the first sector that starts
 * one step before the zero, the offset of the triangles of a mesh); it was compared to it bit for bit until that class was deleted
 * (lot R4.6h), and {@code ShapeGeometryTest} now checks the counts, the bounds and the oddities. The oddities are kept on purpose (decision
 * Q-R4-23, shapes ported as they are): {@code drawTriangles} lifts the triangles by 0.1 along {@code z}, which is horizontal in
 * the map editors; the cone ignores its latitudes; a capsule is cut in an even number of latitudes. Triangles go by three
 * vertices, lines by two.
 */
public final class ShapeGeometry {
	private ShapeGeometry() {
	}

	/**
	 * The triangles of a sphere ({@code z} is the axis).
	 * @param radius the radius
	 * @param lats the bands of latitude
	 * @param longs the sectors of longitude
	 * @return the vertices, 6 for each sector of each band
	 */
	public static List<Vector3f> sphere(final float radius, final int lats, final int longs) {
		final List<Vector3f> tmpVertices = new ArrayList<>();
		for (int iii = 0; iii <= lats; ++iii) {
			final float lat0 = (float) Math.PI * (-0.5f + (float) (iii - 1) / lats);
			final float z0 = radius * (float) Math.sin(lat0);
			final float zr0 = radius * (float) Math.cos(lat0);

			final float lat1 = (float) Math.PI * (-0.5f + (float) (iii) / lats);
			final float z1 = radius * (float) Math.sin(lat1);
			final float zr1 = radius * (float) Math.cos(lat1);

			for (int jjj = 0; jjj < longs; ++jjj) {
				float lng = 2.0f * (float) Math.PI * (jjj - 1) / longs;
				float x = (float) Math.cos(lng);
				float y = (float) Math.sin(lng);
				final Vector3f v1 = new Vector3f(x * zr1, y * zr1, z1);
				final Vector3f v4 = new Vector3f(x * zr0, y * zr0, z0);

				lng = 2 * (float) Math.PI * (jjj) / longs;
				x = (float) Math.cos(lng);
				y = (float) Math.sin(lng);
				final Vector3f v2 = new Vector3f(x * zr1, y * zr1, z1);
				final Vector3f v3 = new Vector3f(x * zr0, y * zr0, z0);

				tmpVertices.add(v1);
				tmpVertices.add(v2);
				tmpVertices.add(v3);

				tmpVertices.add(v1);
				tmpVertices.add(v3);
				tmpVertices.add(v4);
			}
		}
		return tmpVertices;
	}

	/**
	 * The triangles of a capsule: a cylinder of the length {@code size} along {@code z} between two half spheres.
	 * @param radius the radius
	 * @param size the length of the cylinder between the two half spheres
	 * @param lats the bands of latitude of the two half spheres together (cut to an even number, at least 2: each half sphere has a band)
	 * @param longs the sectors of longitude
	 * @return the vertices
	 * @throws IllegalArgumentException when {@code lats} is under 2: the half spheres would divide by zero and every vertex be NaN
	 */
	public static List<Vector3f> capsule(final float radius, final float size, final int lats, final int longs) {
		if (lats < 2) {
			throw new IllegalArgumentException("a capsule has at least 2 bands of latitude (one for each half sphere), not " + lats);
		}
		final List<Vector3f> tmpVertices = new ArrayList<>();
		final int evenLats = lats / 2 * 2;

		// center to border (TOP)
		float offset = size * 0.5f;
		for (int iii = evenLats / 2 + 1; iii <= evenLats; ++iii) {
			final float lat0 = (float) Math.PI * (-0.5f + (float) (iii - 1) / evenLats);
			final float z0 = radius * (float) Math.sin(lat0);
			final float zr0 = radius * (float) Math.cos(lat0);

			final float lat1 = (float) Math.PI * (-0.5f + (float) (iii) / evenLats);
			final float z1 = radius * (float) Math.sin(lat1);
			final float zr1 = radius * (float) Math.cos(lat1);

			for (int jjj = 0; jjj < longs; ++jjj) {
				float lng = 2.0f * (float) Math.PI * (jjj - 1) / longs;
				float x = (float) Math.cos(lng);
				float y = (float) Math.sin(lng);
				final Vector3f v1 = new Vector3f(x * zr1, y * zr1, z1 + offset);
				final Vector3f v4 = new Vector3f(x * zr0, y * zr0, z0 + offset);

				lng = 2 * (float) Math.PI * (jjj) / longs;
				x = (float) Math.cos(lng);
				y = (float) Math.sin(lng);
				final Vector3f v2 = new Vector3f(x * zr1, y * zr1, z1 + offset);
				final Vector3f v3 = new Vector3f(x * zr0, y * zr0, z0 + offset);
				tmpVertices.add(v1);
				tmpVertices.add(v2);
				tmpVertices.add(v3);

				tmpVertices.add(v1);
				tmpVertices.add(v3);
				tmpVertices.add(v4);
			}
		}
		// Cylinder
		for (int jjj = 0; jjj < longs; ++jjj) {
			float lng = 2.0f * (float) Math.PI * (jjj - 1) / longs;

			final float z = size * 0.5f;

			float x = (float) Math.cos(lng) * radius;
			float y = (float) Math.sin(lng) * radius;
			final Vector3f v2 = new Vector3f(x, y, z);
			final Vector3f v2b = new Vector3f(x, y, -z);

			lng = 2.0f * (float) Math.PI * (jjj) / longs;
			x = (float) Math.cos(lng) * radius;
			y = (float) Math.sin(lng) * radius;
			final Vector3f v3 = new Vector3f(x, y, z);
			final Vector3f v3b = new Vector3f(x, y, -z);

			tmpVertices.add(v2);
			tmpVertices.add(v3);
			tmpVertices.add(v3b);

			tmpVertices.add(v2);
			tmpVertices.add(v3b);
			tmpVertices.add(v2b);
		}
		// center to border (BUTTOM)
		offset = -size * 0.5f;
		for (int iii = 0; iii <= evenLats / 2; ++iii) {
			final float lat0 = (float) Math.PI * (-0.5f + (float) (iii - 1) / evenLats);
			final float z0 = radius * (float) Math.sin(lat0);
			final float zr0 = radius * (float) Math.cos(lat0);

			final float lat1 = (float) Math.PI * (-0.5f + (float) (iii) / evenLats);
			final float z1 = radius * (float) Math.sin(lat1);
			final float zr1 = radius * (float) Math.cos(lat1);

			for (int jjj = 0; jjj < longs; ++jjj) {
				float lng = 2.0f * (float) Math.PI * (jjj - 1) / longs;
				float x = (float) Math.cos(lng);
				float y = (float) Math.sin(lng);
				final Vector3f v1 = new Vector3f(x * zr1, y * zr1, z1 + offset);
				final Vector3f v4 = new Vector3f(x * zr0, y * zr0, z0 + offset);

				lng = 2 * (float) Math.PI * (jjj) / longs;
				x = (float) Math.cos(lng);
				y = (float) Math.sin(lng);
				final Vector3f v2 = new Vector3f(x * zr1, y * zr1, z1 + offset);
				final Vector3f v3 = new Vector3f(x * zr0, y * zr0, z0 + offset);
				tmpVertices.add(v1);
				tmpVertices.add(v2);
				tmpVertices.add(v3);

				tmpVertices.add(v1);
				tmpVertices.add(v3);
				tmpVertices.add(v4);
			}
		}
		return tmpVertices;
	}

	/**
	 * The triangles of a cone: the tip at {@code -size / 2} along {@code z}, the base disc at {@code size / 2}. The latitudes
	 * of the call are not read (the cone has none).
	 * @param radius the radius of the base
	 * @param size the height
	 * @param longs the sectors of longitude
	 * @return the vertices, 6 for each sector
	 */
	public static List<Vector3f> cone(final float radius, final float size, final int longs) {
		final List<Vector3f> tmpVertices = new ArrayList<>();
		// center to border (TOP)
		for (int jjj = 0; jjj < longs; ++jjj) {
			float lng = 2.0f * (float) Math.PI * (jjj - 1) / longs;
			final Vector3f v1 = new Vector3f(0.0f, 0.0f, -size / 2);

			float x = (float) Math.cos(lng) * radius;
			float y = (float) Math.sin(lng) * radius;
			final Vector3f v2 = new Vector3f(x, y, size / 2);

			lng = 2.0f * (float) Math.PI * (jjj) / longs;
			x = (float) Math.cos(lng) * radius;
			y = (float) Math.sin(lng) * radius;
			final Vector3f v3 = new Vector3f(x, y, size / 2);
			tmpVertices.add(v1);
			tmpVertices.add(v3);
			tmpVertices.add(v2);
		}
		// center to border (BUTTOM)
		for (int jjj = 0; jjj < longs; ++jjj) {
			float lng = 2.0f * (float) Math.PI * (jjj - 1) / longs;

			final Vector3f v1 = new Vector3f(0.0f, 0.0f, size / 2);

			float x = (float) Math.cos(lng) * radius;
			float y = (float) Math.sin(lng) * radius;
			final Vector3f v2 = new Vector3f(x, y, size / 2);

			lng = 2.0f * (float) Math.PI * (jjj) / longs;
			x = (float) Math.cos(lng) * radius;
			y = (float) Math.sin(lng) * radius;
			final Vector3f v3 = new Vector3f(x, y, size / 2);
			tmpVertices.add(v1);
			tmpVertices.add(v2);
			tmpVertices.add(v3);
		}
		return tmpVertices;
	}

	/**
	 * The segments of the twelve edges of a box (a pair of vertices each).
	 * @param min the corner of the smallest coordinates
	 * @param max the corner of the largest coordinates
	 * @return 24 vertices
	 */
	public static List<Vector3f> cubeLine(final Vector3f min, final Vector3f max) {
		final List<Vector3f> vertices = new ArrayList<>();
		vertices.add(new Vector3f(min.x(), min.y(), min.z()));
		vertices.add(new Vector3f(max.x(), min.y(), min.z()));

		vertices.add(new Vector3f(max.x(), min.y(), min.z()));
		vertices.add(new Vector3f(max.x(), min.y(), max.z()));

		vertices.add(new Vector3f(max.x(), min.y(), max.z()));
		vertices.add(new Vector3f(min.x(), min.y(), max.z()));

		vertices.add(new Vector3f(min.x(), min.y(), max.z()));
		vertices.add(new Vector3f(min.x(), min.y(), min.z()));

		vertices.add(new Vector3f(min.x(), max.y(), min.z()));
		vertices.add(new Vector3f(max.x(), max.y(), min.z()));

		vertices.add(new Vector3f(max.x(), max.y(), min.z()));
		vertices.add(new Vector3f(max.x(), max.y(), max.z()));

		vertices.add(new Vector3f(max.x(), max.y(), max.z()));
		vertices.add(new Vector3f(min.x(), max.y(), max.z()));

		vertices.add(new Vector3f(min.x(), max.y(), max.z()));
		vertices.add(new Vector3f(min.x(), max.y(), min.z()));

		vertices.add(new Vector3f(min.x(), min.y(), min.z()));
		vertices.add(new Vector3f(min.x(), max.y(), min.z()));

		vertices.add(new Vector3f(max.x(), min.y(), min.z()));
		vertices.add(new Vector3f(max.x(), max.y(), min.z()));

		vertices.add(new Vector3f(max.x(), min.y(), max.z()));
		vertices.add(new Vector3f(max.x(), max.y(), max.z()));

		vertices.add(new Vector3f(min.x(), min.y(), max.z()));
		vertices.add(new Vector3f(min.x(), max.y(), max.z()));
		return vertices;
	}

	/**
	 * The triangles of a cylinder along {@code z}: the top disc, the side, the bottom disc.
	 * @param radius the radius
	 * @param size the length
	 * @param longs the sectors of longitude
	 * @return the vertices, 12 for each sector
	 */
	public static List<Vector3f> cylinder(final float radius, final float size, final int longs) {
		final List<Vector3f> tmpVertices = new ArrayList<>();
		// center to border (TOP)
		for (int jjj = 0; jjj < longs; ++jjj) {
			float lng = 2.0f * (float) Math.PI * (jjj - 1) / longs;

			final float z = size * 0.5f;
			final Vector3f v1 = new Vector3f(0.0f, 0.0f, z);

			float x = (float) Math.cos(lng) * radius;
			float y = (float) Math.sin(lng) * radius;
			final Vector3f v2 = new Vector3f(x, y, z);

			lng = 2.0f * (float) Math.PI * (jjj) / longs;
			x = (float) Math.cos(lng) * radius;
			y = (float) Math.sin(lng) * radius;
			final Vector3f v3 = new Vector3f(x, y, z);
			tmpVertices.add(v1);
			tmpVertices.add(v3);
			tmpVertices.add(v2);
		}
		// Cylinder
		for (int jjj = 0; jjj < longs; ++jjj) {
			float lng = 2.0f * (float) Math.PI * (jjj - 1) / longs;

			final float z = size * 0.5f;

			float x = (float) Math.cos(lng) * radius;
			float y = (float) Math.sin(lng) * radius;
			final Vector3f v2 = new Vector3f(x, y, z);
			final Vector3f v2b = new Vector3f(x, y, -z);

			lng = 2.0f * (float) Math.PI * (jjj) / longs;
			x = (float) Math.cos(lng) * radius;
			y = (float) Math.sin(lng) * radius;
			final Vector3f v3 = new Vector3f(x, y, z);
			final Vector3f v3b = new Vector3f(x, y, -z);

			tmpVertices.add(v2);
			tmpVertices.add(v3);
			tmpVertices.add(v3b);

			tmpVertices.add(v2);
			tmpVertices.add(v3b);
			tmpVertices.add(v2b);
		}
		// center to border (BUTTOM)
		for (int jjj = 0; jjj < longs; ++jjj) {
			float lng = 2.0f * (float) Math.PI * (jjj - 1) / longs;

			final float z = size * -0.5f;
			final Vector3f v1 = new Vector3f(0.0f, 0.0f, z);

			float x = (float) Math.cos(lng) * radius;
			float y = (float) Math.sin(lng) * radius;
			final Vector3f v2 = new Vector3f(x, y, z);

			lng = 2.0f * (float) Math.PI * (jjj) / longs;
			x = (float) Math.cos(lng) * radius;
			y = (float) Math.sin(lng) * radius;
			final Vector3f v3 = new Vector3f(x, y, z);
			tmpVertices.add(v1);
			tmpVertices.add(v2);
			tmpVertices.add(v3);
		}
		return tmpVertices;
	}

	/**
	 * The twelve triangles of a box of half sizes {@code size}, centred on the origin.
	 * @param size the half sizes
	 * @return 36 vertices
	 */
	public static List<Vector3f> square(final Vector3f size) {
		final List<Vector3f> tmpVertices = new ArrayList<>();
		final int[] indices = { 0, 1, 2, 3, 2, 1, 4, 0, 6, 6, 0, 2, 5, 1, 4, 4, 1, 0, 7, 3, 1, 7, 1, 5, 5, 4, 7, 7, 4,
				6, 7, 2, 3, 7, 6, 2 };
		final Vector3f[] vertices = { new Vector3f(size.x(), size.y(), size.z()),
				new Vector3f(-size.x(), size.y(), size.z()), new Vector3f(size.x(), -size.y(), size.z()),
				new Vector3f(-size.x(), -size.y(), size.z()), new Vector3f(size.x(), size.y(), -size.z()),
				new Vector3f(-size.x(), size.y(), -size.z()), new Vector3f(size.x(), -size.y(), -size.z()),
				new Vector3f(-size.x(), -size.y(), -size.z()) };
		for (int iii = 0; iii < 36; iii += 3) {
			tmpVertices.add(vertices[indices[iii]]);
			tmpVertices.add(vertices[indices[iii + 1]]);
			tmpVertices.add(vertices[indices[iii + 2]]);
		}
		return tmpVertices;
	}

	/**
	 * One triangle.
	 * @param p1 the first corner
	 * @param p2 the second corner
	 * @param p3 the third corner
	 * @return the three vertices
	 */
	public static List<Vector3f> triangle(final Vector3f p1, final Vector3f p2, final Vector3f p3) {
		final List<Vector3f> tmpVertices = new ArrayList<>();
		tmpVertices.add(p1);
		tmpVertices.add(p2);
		tmpVertices.add(p3);
		return tmpVertices;
	}

	/**
	 * The triangles of an indexed mesh, each corner moved by {@code offset}. A trailing index that does not make a triangle is
	 * left out.
	 * @param vertex the corners
	 * @param indice the indices, three for each triangle
	 * @param offset what is added to each corner
	 * @return three vertices for each triangle
	 */
	public static List<Vector3f> triangles(final List<Vector3f> vertex, final List<Integer> indice, final Vector3f offset) {
		final List<Vector3f> tmpVertices = new ArrayList<>();
		for (int iii = 0; iii < indice.size() / 3; ++iii) {
			tmpVertices.add(vertex.get(indice.get(iii * 3 + 0)).add(offset));
			tmpVertices.add(vertex.get(indice.get(iii * 3 + 1)).add(offset));
			tmpVertices.add(vertex.get(indice.get(iii * 3 + 2)).add(offset));
		}
		return tmpVertices;
	}
}
