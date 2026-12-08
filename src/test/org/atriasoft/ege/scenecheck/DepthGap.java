package org.atriasoft.ege.scenecheck;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector3f;

/**
 * The depth between the two closest surfaces at a pixel, computed on the CPU in double precision from the triangles and the
 * lines of a scene (lot R4.6b of gale/doc/RENDER_R4_EDITORS.md): what the class <i>contact</i> says about a pixel that took another
 * side in the two ways to draw, that the surface that won and the one that lost were less than a few units of the 24-bit depth
 * apart. A pixel is hit by a triangle when its centre is inside it, by a line when its centre is within 0.75 pixel of the segment.
 */
final class DepthGap {
	/** The levels of a 24-bit depth buffer. */
	private static final double LEVELS = 16777215.0;

	private final int width;
	private final int height;
	private final Matrix4f projection;
	private final Matrix4f camera;
	/** Screen x, y and depth in [0, 1] of the three corners of each triangle. */
	private final List<double[]> triangles = new ArrayList<>();
	/** Screen x, y and depth of the two ends of each segment. */
	private final List<double[]> lines = new ArrayList<>();

	DepthGap(final int width, final int height, final Matrix4f projection, final Matrix4f camera) {
		this.width = width;
		this.height = height;
		this.projection = projection;
		this.camera = camera;
	}

	private static double[] apply(final Matrix4f m, final double x, final double y, final double z, final double w) {
		return new double[] { m.a1() * x + m.b1() * y + m.c1() * z + m.d1() * w, m.a2() * x + m.b2() * y + m.c2() * z + m.d2() * w,
				m.a3() * x + m.b3() * y + m.c3() * z + m.d3() * w, m.a4() * x + m.b4() * y + m.c4() * z + m.d4() * w };
	}

	/** The screen position and the depth of a world point; null behind the eye. */
	private double[] screen(final Matrix4f transform, final Vector3f point) {
		final double[] world = DepthGap.apply(transform, point.x(), point.y(), point.z(), 1.0);
		final double[] view = DepthGap.apply(this.camera, world[0], world[1], world[2], world[3]);
		final double[] clip = DepthGap.apply(this.projection, view[0], view[1], view[2], view[3]);
		if (clip[3] <= 1e-9) {
			return null;
		}
		return new double[] { (clip[0] / clip[3] * 0.5 + 0.5) * this.width, (1.0 - (clip[1] / clip[3] * 0.5 + 0.5)) * this.height,
				clip[2] / clip[3] * 0.5 + 0.5 };
	}

	/**
	 * Add triangles.
	 * @param vertices three corners for each
	 * @param transform the place of the shape in the world
	 */
	void addTriangles(final List<Vector3f> vertices, final Matrix4f transform) {
		for (int i = 0; i + 2 < vertices.size(); i += 3) {
			final double[] a = screen(transform, vertices.get(i));
			final double[] b = screen(transform, vertices.get(i + 1));
			final double[] c = screen(transform, vertices.get(i + 2));
			if (a != null && b != null && c != null) {
				this.triangles.add(new double[] { a[0], a[1], a[2], b[0], b[1], b[2], c[0], c[1], c[2] });
			}
		}
	}

	/**
	 * Add segments.
	 * @param vertices two ends for each
	 * @param transform the place of the shape in the world
	 */
	void addLines(final List<Vector3f> vertices, final Matrix4f transform) {
		for (int i = 0; i + 1 < vertices.size(); i += 2) {
			final double[] a = screen(transform, vertices.get(i));
			final double[] b = screen(transform, vertices.get(i + 1));
			if (a != null && b != null) {
				this.lines.add(new double[] { a[0], a[1], a[2], b[0], b[1], b[2] });
			}
		}
	}

	/**
	 * The smallest gap between two surfaces that cover a pixel: the pairs that decide, by their depth test, which fragments are kept
	 * (two surfaces drawn on each other, a shape on the terrain, a shape on itself where it folds or doubles).
	 * @param x the column, from the left
	 * @param y the row, from the top
	 * @return the gap in levels of a 24-bit depth buffer, -1 when fewer than two surfaces cover the pixel
	 */
	double gap(final int x, final int y) {
		return hits(x, y, null);
	}

	/** The depths of every surface at a pixel, for the log. */
	String describe(final int x, final int y) {
		final StringBuilder out = new StringBuilder();
		hits(x, y, out);
		return out.toString();
	}

	private double hits(final int x, final int y, final StringBuilder log) {
		final double px = x + 0.5;
		final double py = y + 0.5;
		final List<Double> hits = new ArrayList<>();
		for (final double[] t : this.triangles) {
			final double det = (t[4] - t[7]) * (t[0] - t[6]) + (t[6] - t[3]) * (t[1] - t[7]);
			if (Math.abs(det) < 1e-12) {
				continue;
			}
			final double l1 = ((t[4] - t[7]) * (px - t[6]) + (t[6] - t[3]) * (py - t[7])) / det;
			final double l2 = ((t[7] - t[1]) * (px - t[6]) + (t[0] - t[6]) * (py - t[7])) / det;
			final double l3 = 1.0 - l1 - l2;
			final double eps = -1e-6;
			if (l1 >= eps && l2 >= eps && l3 >= eps) {
				hits.add(l1 * t[2] + l2 * t[5] + l3 * t[8]);
			}
		}
		for (final double[] s : this.lines) {
			final double dx = s[3] - s[0];
			final double dy = s[4] - s[1];
			final double length2 = dx * dx + dy * dy;
			if (length2 < 1e-12) {
				continue;
			}
			final double t = Math.max(0.0, Math.min(1.0, ((px - s[0]) * dx + (py - s[1]) * dy) / length2));
			final double distance = Math.hypot(px - (s[0] + t * dx), py - (s[1] + t * dy));
			if (distance <= 0.75) {
				hits.add(s[2] + t * (s[5] - s[2]));
			}
		}
		final double[] sorted = hits.stream().mapToDouble(Double::doubleValue).sorted().toArray();
		if (log != null) {
			for (final double h : sorted) {
				log.append(String.format(java.util.Locale.ROOT, " %.1f", h * DepthGap.LEVELS));
			}
		}
		if (hits.size() < 2) {
			return -1.0;
		}
		double least = Double.MAX_VALUE;
		for (int i = 1; i < sorted.length; i++) {
			least = Math.min(least, sorted[i] - sorted[i - 1]);
		}
		return least * DepthGap.LEVELS;
	}

	/** How many surfaces were added, for the log. */
	@Override
	public String toString() {
		return this.triangles.size() + " triangles, " + this.lines.size() + " segments " + Arrays.toString(new int[] { this.width, this.height });
	}
}
