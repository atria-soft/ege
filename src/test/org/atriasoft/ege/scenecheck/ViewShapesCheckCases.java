package org.atriasoft.ege.scenecheck;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector3f;

/**
 * The shapes of the check of {@code ViewShapes} against the facade's coloured 3D object (lot R4.6b of
 * gale/doc/RENDER_R4_EDITORS.md): a terrain in the way the editors have it (y up, a flat part at exactly 0 and a hill and a pond
 * of compact support, drawn by the render API), and one case for each shape and each way the editors call it, with the
 * parameters of their calls (a vertical brush cylinder, a cone tip up, a water plane at the level of the hill's flank, the
 * checker mesh on the terrain heights lifted by 0.05, a line on the ground). Each case is written once against
 * {@link ShapePort}.
 */
final class ViewShapesCheckCases {
	/** The cells of the terrain and where it starts. */
	static final float CELL = 0.5f;
	static final float X0 = -10.0f;
	static final float Z0 = -6.0f;
	static final int NX = 40;
	static final int NZ = 32;
	/**
	 * The prefix of the cases about the blend the facade's first draw of a frame inherits (gale/doc/RENDER_R4_EDITORS.md section 7,
	 * R4.6b corrections): they are drawn with no draw before them.
	 */
	static final String INHERIT = "inherit_";

	private static final Color YELLOW = new Color(1.0f, 1.0f, 0.0f, 1.0f);
	private static final Color YELLOW_T = new Color(1.0f, 0.8f, 0.0f, 0.6f);
	private static final Color RED_T = new Color(1.0f, 0.15f, 0.15f, 0.6f);
	private static final Color BLUE_T = new Color(0.15f, 0.3f, 1.0f, 0.6f);
	private static final Color WATER = new Color(0.1f, 0.35f, 0.8f, 0.35f);
	private static final Color MAGENTA = new Color(1.0f, 0.15f, 0.85f, 1.0f);
	private static final Color MAGENTA_T = new Color(1.0f, 0.15f, 0.85f, 0.7f);
	private static final Color ORANGE = new Color(1.0f, 0.85f, 0.15f, 1.0f);
	private static final Color ORANGE_T = new Color(1.0f, 0.85f, 0.15f, 0.7f);
	private static final Color WHITE = new Color(1.0f, 1.0f, 1.0f, 1.0f);
	private static final Color CYAN = new Color(0.1f, 0.9f, 0.9f, 1.0f);
	private static final Color GREEN_T = new Color(0.2f, 1.0f, 0.3f, 0.5f);

	private ViewShapesCheckCases() {
	}

	/** The height of the terrain: flat at exactly 0 away from the hill (3, 2) and the pond (-4, 4), which have a compact support. */
	static float height(final float x, final float z) {
		return ViewShapesCheckCases.bump(x - 3.0f, z - 2.0f, 4.0f) * 0.9f - ViewShapesCheckCases.bump(x + 4.0f, z - 4.0f, 3.0f) * 0.5f;
	}

	private static float bump(final float dx, final float dz, final float radius) {
		final float r2 = (dx * dx + dz * dz) / (radius * radius);
		if (r2 >= 1.0f) {
			return 0.0f;
		}
		return (1.0f - r2) * (1.0f - r2);
	}

	/**
	 * The triangles of the terrain, in two colours that alternate by cell like the editors' checker.
	 * @param colorB whether the cells of the second colour are asked
	 * @return the vertices, three for each triangle
	 */
	static List<Vector3f> terrain(final boolean colorB) {
		final List<Vector3f> vertices = new ArrayList<>();
		for (int zi = 0; zi < ViewShapesCheckCases.NZ; zi++) {
			for (int xi = 0; xi < ViewShapesCheckCases.NX; xi++) {
				if ((((xi + zi) & 1) == 1) != colorB) {
					continue;
				}
				final float x0 = ViewShapesCheckCases.X0 + xi * ViewShapesCheckCases.CELL;
				final float x1 = x0 + ViewShapesCheckCases.CELL;
				final float z0 = ViewShapesCheckCases.Z0 + zi * ViewShapesCheckCases.CELL;
				final float z1 = z0 + ViewShapesCheckCases.CELL;
				final Vector3f v00 = new Vector3f(x0, ViewShapesCheckCases.height(x0, z0), z0);
				final Vector3f v10 = new Vector3f(x1, ViewShapesCheckCases.height(x1, z0), z0);
				final Vector3f v11 = new Vector3f(x1, ViewShapesCheckCases.height(x1, z1), z1);
				final Vector3f v01 = new Vector3f(x0, ViewShapesCheckCases.height(x0, z1), z1);
				vertices.add(v00);
				vertices.add(v10);
				vertices.add(v11);
				vertices.add(v00);
				vertices.add(v11);
				vertices.add(v01);
			}
		}
		return vertices;
	}

	/** The colour of the cells of the terrain. */
	static Color terrainColor(final boolean colorB) {
		return colorB ? new Color(0.45f, 0.45f, 0.2f, 1.0f) : new Color(0.3f, 0.6f, 0.25f, 1.0f);
	}

	/** A checker mesh over a rectangle of cells, as {@code ToolMapHeight.drawCheckerMesh}: the vertices and the indices of one colour. */
	private static Map.Entry<List<Vector3f>, List<Integer>> checker(final int xi0, final int zi0, final int w, final int d, final float lift,
			final boolean colorB) {
		final List<Vector3f> verts = new ArrayList<>();
		final List<Integer> idx = new ArrayList<>();
		for (int zi = zi0; zi < zi0 + d; zi++) {
			for (int xi = xi0; xi < xi0 + w; xi++) {
				if ((((xi + zi) & 1) == 1) != colorB) {
					continue;
				}
				final float wx0 = ViewShapesCheckCases.X0 + xi * ViewShapesCheckCases.CELL;
				final float wx1 = wx0 + ViewShapesCheckCases.CELL;
				final float wz0 = ViewShapesCheckCases.Z0 + zi * ViewShapesCheckCases.CELL;
				final float wz1 = wz0 + ViewShapesCheckCases.CELL;
				final int base = verts.size();
				verts.add(new Vector3f(wx0, ViewShapesCheckCases.height(wx0, wz0) + lift, wz0));
				verts.add(new Vector3f(wx1, ViewShapesCheckCases.height(wx1, wz0) + lift, wz0));
				verts.add(new Vector3f(wx1, ViewShapesCheckCases.height(wx1, wz1) + lift, wz1));
				verts.add(new Vector3f(wx0, ViewShapesCheckCases.height(wx0, wz1) + lift, wz1));
				idx.add(base);
				idx.add(base + 1);
				idx.add(base + 2);
				idx.add(base);
				idx.add(base + 2);
				idx.add(base + 3);
			}
		}
		return Map.entry(verts, idx);
	}

	private static void checkerMesh(final ShapePort port, final float lift, final Color a, final Color b, final Vector3f offset) {
		final Map.Entry<List<Vector3f>, List<Integer>> meshA = ViewShapesCheckCases.checker(22, 6, 14, 12, lift, false);
		final Map.Entry<List<Vector3f>, List<Integer>> meshB = ViewShapesCheckCases.checker(22, 6, 14, 12, lift, true);
		if (offset == null) {
			port.drawTriangles(meshA.getKey(), meshA.getValue(), Matrix4f.IDENTITY, a);
			port.drawTriangles(meshB.getKey(), meshB.getValue(), Matrix4f.IDENTITY, b);
		} else {
			port.drawTriangles(meshA.getKey(), meshA.getValue(), Matrix4f.IDENTITY, a, offset);
			port.drawTriangles(meshB.getKey(), meshB.getValue(), Matrix4f.IDENTITY, b, offset);
		}
	}

	private static Matrix4f at(final float x, final float y, final float z) {
		return Matrix4f.createMatrixTranslate(new Vector3f(x, y, z));
	}

	/** The cylinder along z turned to stand along y, and moved. */
	private static Matrix4f standing(final float x, final float y, final float z) {
		return ViewShapesCheckCases.at(x, y, z).multiply(Matrix4f.createMatrixRotate(new Vector3f(1, 0, 0), (float) (-Math.PI * 0.5)));
	}

	/** A plane of two triangles for each of 10 x 10 cells at a level, as {@code WaterPlane}. */
	private static List<Vector3f> plane(final float level) {
		final List<Vector3f> vertices = new ArrayList<>();
		final float w = 18.0f;
		final float d = 14.0f;
		for (int z = 0; z < 10; z++) {
			for (int x = 0; x < 10; x++) {
				final float x0 = -9.0f + x * w / 10;
				final float x1 = -9.0f + (x + 1) * w / 10;
				final float z0 = -5.0f + z * d / 10;
				final float z1 = -5.0f + (z + 1) * d / 10;
				vertices.add(new Vector3f(x0, level, z0));
				vertices.add(new Vector3f(x1, level, z0));
				vertices.add(new Vector3f(x0, level, z1));
				vertices.add(new Vector3f(x1, level, z0));
				vertices.add(new Vector3f(x1, level, z1));
				vertices.add(new Vector3f(x0, level, z1));
			}
		}
		return vertices;
	}

	/** The cases, by name, in the order they are drawn. */
	static Map<String, Consumer<ShapePort>> cases() {
		final Map<String, Consumer<ShapePort>> cases = new LinkedHashMap<>();
		cases.put("lines", port -> {
			// above, across the hill, and through the ground (it crosses the plane y = 0)
			port.drawLine(List.of(new Vector3f(-6, 0.5f, -3), new Vector3f(6, 0.5f, 5), new Vector3f(-6, 1.5f, 0), new Vector3f(6, 1.5f, 0),
					new Vector3f(3, -0.5f, -4), new Vector3f(3, 2.0f, 6)), ViewShapesCheckCases.YELLOW, Matrix4f.IDENTITY, false, true);
		});
		cases.put("lines_on_ground", port -> {
			// on the flat ground, exactly at its level: the ties of one pixel lines
			final List<Vector3f> lines = new ArrayList<>();
			for (int i = 0; i < 6; i++) {
				lines.add(new Vector3f(-9.0f, 0.0f, -4.0f + i * 0.5f));
				lines.add(new Vector3f(-3.0f, 0.0f, -4.0f + i * 0.5f + 0.25f));
			}
			port.drawLine(lines, ViewShapesCheckCases.MAGENTA, Matrix4f.IDENTITY, false, true);
		});
		cases.put("lines_translucent", port -> port.drawLine(
				List.of(new Vector3f(-8, 0.2f, 6), new Vector3f(8, 0.2f, -2), new Vector3f(-8, 0.9f, 2), new Vector3f(8, 0.9f, 2)),
				ViewShapesCheckCases.YELLOW_T, Matrix4f.IDENTITY, false, true));
		cases.put("cube_line", port -> port.drawCubeLine(new Vector3f(-2.5f, 0.0f, -4.0f), new Vector3f(-0.5f, 1.5f, -2.0f),
				ViewShapesCheckCases.CYAN, Matrix4f.IDENTITY, false, true));
		cases.put("water", port -> port.draw(ViewShapesCheckCases.plane(0.3f), ViewShapesCheckCases.WATER, false, true));
		cases.put("water_placed", port -> port.draw(ViewShapesCheckCases.plane(0.0f), ViewShapesCheckCases.WATER, ViewShapesCheckCases.at(0, 0.3f, 0),
				false, true));
		cases.put("water_flat", port -> port.draw(ViewShapesCheckCases.plane(0.0f), ViewShapesCheckCases.WATER, false, true));
		cases.put("draw_written", port -> port.draw(List.of(new Vector3f(-1, 0.0f, 6), new Vector3f(7, 0.0f, 6), new Vector3f(3, 2.0f, -2),
				new Vector3f(-2, 1.0f, -1), new Vector3f(2, 1.0f, 1), new Vector3f(1, 0.2f, 4)), ViewShapesCheckCases.ORANGE, Matrix4f.IDENTITY, true,
				true));
		cases.put("draw_unwritten_over_written", port -> {
			// the second is behind the first, which writes: it is cut where it is behind, blended where it is not
			port.draw(List.of(new Vector3f(-4, 0.5f, 1), new Vector3f(2, 0.5f, 1), new Vector3f(-1, 3.0f, 1)), ViewShapesCheckCases.ORANGE_T,
					Matrix4f.IDENTITY, true, true);
			port.draw(List.of(new Vector3f(-3, 0.2f, 0), new Vector3f(3, 0.2f, 0), new Vector3f(0, 2.5f, 2)), ViewShapesCheckCases.MAGENTA_T,
					Matrix4f.IDENTITY, false, true);
		});
		cases.put("sphere", port -> {
			port.drawSphere(0.6f, 8, 8, ViewShapesCheckCases.at(-1.0f, 1.0f, 1.0f), ViewShapesCheckCases.MAGENTA);
			port.drawSphere(0.4f, 10, 10, ViewShapesCheckCases.at(4.0f, 1.5f, 3.0f), ViewShapesCheckCases.ORANGE);
		});
		cases.put("sphere_buried", port -> {
			// half in the flat ground, then on the hill
			port.drawSphere(1.0f, 12, 16, ViewShapesCheckCases.at(-5.0f, 0.0f, -2.0f), new Color(1.0f, 0.5f, 0.0f, 0.9f));
			port.drawSphere(1.0f, 12, 16, ViewShapesCheckCases.at(3.0f, 0.9f, 2.0f), new Color(0.6f, 0.2f, 1.0f, 0.9f));
		});
		cases.put("cylinder_brush", port -> {
			port.drawCylinder(2.0f, 3.0f, 10, 22, ViewShapesCheckCases.standing(3.0f, 0.9f, 2.0f), ViewShapesCheckCases.RED_T, false, true);
			port.drawCylinder(2.0f, 0.2f, 16, 1, ViewShapesCheckCases.standing(3.0f, 1.2f, 2.0f), ViewShapesCheckCases.RED_T, false, true);
			port.drawCylinder(2.0f, 0.2f, 16, 1, ViewShapesCheckCases.standing(3.0f, -0.3f, 2.0f), ViewShapesCheckCases.BLUE_T, false, true);
		});
		cases.put("cylinder", port -> {
			port.drawCylinder(0.5f, 1.5f, 4, 12, ViewShapesCheckCases.standing(-5.5f, 0.75f, 5.0f), ViewShapesCheckCases.CYAN);
			port.drawCylinder(0.8f, 2.0f, 4, 12, ViewShapesCheckCases.standing(-4.0f, 0.5f, 4.0f), ViewShapesCheckCases.GREEN_T, true, true);
			port.drawCylinder(0.3f, 4.0f, 6, 8, ViewShapesCheckCases.at(-2.0f, 0.5f, 0.0f), ViewShapesCheckCases.WHITE, false, true);
		});
		cases.put("disc_coplanar", port -> {
			// a disc exactly at the level of the flat ground, size 0: the worst contact
			port.drawCylinder(1.5f, 0.0f, 4, 24, ViewShapesCheckCases.standing(-6.0f, 0.0f, -2.0f), ViewShapesCheckCases.RED_T, false, true);
			port.drawCylinder(1.0f, 0.2f, 4, 24, ViewShapesCheckCases.standing(-6.0f, 0.0f, 1.0f), ViewShapesCheckCases.BLUE_T, false, true);
		});
		cases.put("cone", port -> {
			final Matrix4f up = Matrix4f.createMatrixRotate(new Vector3f(1, 0, 0), (float) (Math.PI * 0.5));
			port.drawCone(0.6f, 1.5f, 1, 12, ViewShapesCheckCases.at(-1.0f, 0.75f, -2.0f).multiply(up), ViewShapesCheckCases.MAGENTA);
			port.drawCone(0.5f, 1.2f, 1, 12, ViewShapesCheckCases.at(1.0f, 1.3f, 4.0f).multiply(up), ViewShapesCheckCases.ORANGE_T);
			port.drawCone(0.4f, 1.0f, 1, 12, ViewShapesCheckCases.at(3.0f, 0.9f, 2.0f).multiply(up), ViewShapesCheckCases.CYAN);
		});
		cases.put("capsule", port -> {
			port.drawCapsule(0.4f, 1.0f, 8, 12, ViewShapesCheckCases.at(-7.0f, 1.0f, -1.0f).multiply(Matrix4f.createMatrixRotate(new Vector3f(1, 0, 0),
					(float) (Math.PI * 0.5))), ViewShapesCheckCases.CYAN);
			port.drawCapsule(0.5f, 2.0f, 7, 10, ViewShapesCheckCases.at(0.0f, 0.5f, 3.0f), ViewShapesCheckCases.ORANGE_T);
		});
		cases.put("square", port -> {
			port.drawSquare(new Vector3f(0.5f, 0.5f, 0.5f), ViewShapesCheckCases.at(-3.0f, 0.5f, -4.0f), ViewShapesCheckCases.MAGENTA);
			port.drawSquare(new Vector3f(1.0f, 0.3f, 0.7f), ViewShapesCheckCases.at(0.0f, 0.0f, -2.0f), ViewShapesCheckCases.GREEN_T);
		});
		cases.put("triangle", port -> {
			port.drawTriangle(new Vector3f(-2, -0.5f, 5), new Vector3f(2, -0.5f, 5), new Vector3f(0, 1.5f, 2), Matrix4f.IDENTITY,
					ViewShapesCheckCases.ORANGE);
			port.drawTriangle(new Vector3f(0, 0, 0), new Vector3f(2, 0, 0), new Vector3f(0, 1.2f, 0.5f), ViewShapesCheckCases.at(5, 0, -3),
					ViewShapesCheckCases.MAGENTA_T);
		});
		cases.put("triangles_checker", port -> ViewShapesCheckCases.checkerMesh(port, 0.05f, new Color(1.0f, 0.15f, 0.85f, 0.8f),
				new Color(1.0f, 0.85f, 0.15f, 0.8f), null));
		cases.put("triangles_checker_opaque", port -> ViewShapesCheckCases.checkerMesh(port, 0.05f, ViewShapesCheckCases.MAGENTA,
				ViewShapesCheckCases.ORANGE, null));
		cases.put("triangles_coplanar", port -> ViewShapesCheckCases.checkerMesh(port, 0.0f, new Color(1.0f, 0.15f, 0.85f, 0.8f),
				new Color(1.0f, 0.85f, 0.15f, 0.8f), new Vector3f(0, 0, 0)));
		cases.put("triangles_offset", port -> ViewShapesCheckCases.checkerMesh(port, 0.0f, ViewShapesCheckCases.MAGENTA,
				ViewShapesCheckCases.ORANGE, new Vector3f(0, 0.02f, 0)));
		cases.put("draw4", port -> port.draw(List.of(new Vector3f(-4, 0.0f, 7), new Vector3f(4, 0.0f, 7), new Vector3f(0, 2.5f, 7),
				new Vector3f(-1, 0.0f, 3), new Vector3f(6, 0.0f, 3), new Vector3f(2, 3.0f, 5)), ViewShapesCheckCases.GREEN_T, true, true));
		cases.put("session", port -> {
			port.draw(ViewShapesCheckCases.plane(0.3f), ViewShapesCheckCases.WATER, false, true);
			ViewShapesCheckCases.checkerMesh(port, 0.05f, new Color(1.0f, 0.15f, 0.85f, 0.8f), new Color(1.0f, 0.85f, 0.15f, 0.8f), null);
			port.drawCylinder(2.0f, 3.0f, 10, 22, ViewShapesCheckCases.standing(3.0f, 0.9f, 2.0f), ViewShapesCheckCases.RED_T, false, true);
			port.drawSphere(0.6f, 8, 8, ViewShapesCheckCases.at(-1.0f, 1.0f, 1.0f), ViewShapesCheckCases.MAGENTA);
			port.drawLine(List.of(new Vector3f(-6, 0.5f, -3), new Vector3f(6, 0.5f, 5)), ViewShapesCheckCases.YELLOW, Matrix4f.IDENTITY, false, true);
			port.drawCone(0.6f, 1.5f, 1, 12, ViewShapesCheckCases.at(-1.0f, 0.75f, -2.0f).multiply(Matrix4f.createMatrixRotate(new Vector3f(1, 0, 0),
					(float) (Math.PI * 0.5))), ViewShapesCheckCases.MAGENTA);
			port.drawCubeLine(new Vector3f(-2.5f, 0.0f, -4.0f), new Vector3f(-0.5f, 1.5f, -2.0f), ViewShapesCheckCases.CYAN, Matrix4f.IDENTITY, false,
					true);
			port.drawSquare(new Vector3f(0.5f, 0.5f, 0.5f), ViewShapesCheckCases.at(-3.0f, 0.5f, -4.0f), ViewShapesCheckCases.MAGENTA);
			port.drawCapsule(0.5f, 2.0f, 7, 10, ViewShapesCheckCases.at(0.0f, 0.5f, 3.0f), ViewShapesCheckCases.ORANGE_T);
		});
		// the first draw of the frame inherits the blend the hand-off left on, and the shader writes the alpha 0.3: an opaque colour
		// is drawn at 30 % by the facade, at 100 % by ViewShapes (no blend for an alpha of 1)
		cases.put(ViewShapesCheckCases.INHERIT + "opaque_first", port -> ViewShapesCheckCases.checkerMesh(port, 0.05f, ViewShapesCheckCases.MAGENTA,
				ViewShapesCheckCases.ORANGE, null));
		// the port of the editors' checker: a colour whose alpha is under 1 blends in both ways, at the 0.3 of the shader
		cases.put(ViewShapesCheckCases.INHERIT + "alpha_first", port -> ViewShapesCheckCases.checkerMesh(port, 0.05f,
				new Color(1.0f, 0.15f, 0.85f, 0.99f), new Color(1.0f, 0.85f, 0.15f, 0.99f), null));
		// only the draws before the first translucent one inherit: the first and the second differ, the last (after the translucent) not
		cases.put(ViewShapesCheckCases.INHERIT + "order", port -> {
			port.drawSquare(new Vector3f(1.0f, 1.0f, 1.0f), ViewShapesCheckCases.at(-6.0f, 0.5f, 3.0f), ViewShapesCheckCases.MAGENTA);
			port.drawSquare(new Vector3f(1.0f, 1.0f, 1.0f), ViewShapesCheckCases.at(-3.0f, 0.5f, 3.0f), ViewShapesCheckCases.ORANGE_T);
			port.drawSquare(new Vector3f(1.0f, 1.0f, 1.0f), ViewShapesCheckCases.at(0.0f, 0.5f, 3.0f), ViewShapesCheckCases.CYAN);
		});
		return cases;
	}
}
