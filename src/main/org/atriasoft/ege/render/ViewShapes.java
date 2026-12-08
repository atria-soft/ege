package org.atriasoft.ege.render;

import java.util.List;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector3f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The shapes the map editors draw over their 3D view (lot R4.6b of gale/doc/RENDER_R4_EDITORS.md section 2.1): the signatures
 * and the meaning of gale's {@code ResourceColored3DObject} (lines, spheres, capsules, cones, cylinders, boxes in lines, squares,
 * triangles), drawn by the {@link ShapeRenderer} of the view instead of the facade. The corners come from {@link ShapeGeometry},
 * the geometry of that object copied as it is.
 * <p>
 * <b>The scope.</b> A {@code ViewShapes} holds nothing: it draws into the scope that is open on the rendering thread
 * ({@link #open}), the one {@code Ege3DSceneWidget} opens around {@code onDrawScene()}, on the pass of the view with the
 * projection of the view and the matrix of its camera. Outside a scope nothing is drawn, with one warning for the process. A scope is never kept from one
 * frame to the next: the vertices of a draw are valid in the frame of the pass only.
 * <p>
 * <b>What a flag means.</b> {@code depthtest} true tests {@code LESS} and writes the depth when {@code updateDepthBuffer} is true;
 * {@code depthtest} false does not test and does not write (the facade left the test as the caller had it: no editor draws so).
 * A colour whose alpha is under 1 blends ({@code SRC_ALPHA, ONE_MINUS_SRC_ALPHA}), an opaque one does not. <b>The facade's opaque draw
 * kept the blend its caller had set</b>, and both colour shaders write the alpha 0.3 ({@code io_color = vec4(in_colors.xyz, 0.3)}): an
 * opaque draw that comes before the first translucent draw of a frame inherits the blend that {@code FacadeHandOff.give} leaves on, and
 * is drawn at 30 % (the checker of {@code ToolMapHeight}); a translucent draw switches the blend off after it. That inherited state is
 * not reproduced here: give such a draw a colour whose alpha is under 1 (the shader forces 0.3, so the pixels stay the same). No culling, filled
 * polygons, lines of one pixel, no polygon offset. The facade's draws left the depth test off after a tested draw: here
 * nothing is left behind. The depth is the one of the render API, in [0, 1] (the projection of the view is converted once in
 * {@link ShapeRenderer#begin}), where the facade's was in [-1, 1]: a shape and the terrain that are at a rounding of the depth
 * from each other may take another side of a pixel (the class <i>contact</i> of the document).
 * <p>
 * The oddities of the object are kept, as the decision Q-R4-23 wants: {@link #drawTriangles(List, List, Matrix4f, Color)} lifts the
 * triangles by 0.1 along {@code z} (horizontal in the editors), {@link #draw(List, Color, boolean, boolean)} ignores the
 * transformation (none), {@link #drawLine} draws pairs of vertices. Rendering thread only.
 */
public final class ViewShapes {
	private static final Logger LOGGER = LoggerFactory.getLogger(ViewShapes.class);
	/** The lift of the triangles of a mesh when the caller gives no offset: 0.1 along {@code z}. */
	private static final Vector3f MESH_OFFSET = new Vector3f(0.0f, 0.0f, 0.1f);

	/** The scope open on the rendering thread, null outside one. */
	private static Scope current;
	/** Whether the draw outside a scope was reported: once for the process, so that a draw outside the scope of every frame logs once. */
	private static boolean warned;

	/**
	 * A scope open on the pass of a view: until {@link #close} the shapes of every {@link ViewShapes} go into it.
	 */
	public static final class Scope implements AutoCloseable {
		private final ShapeRenderer shapes;
		private final ViewPass pass;
		private final SceneView view;
		private final Scope outer;
		private boolean closed;

		private Scope(final ShapeRenderer shapes, final ViewPass pass, final SceneView view, final Scope outer) {
			this.shapes = shapes;
			this.pass = pass;
			this.view = view;
			this.outer = outer;
		}

		/**
		 * The view the scope draws.
		 * @return the view
		 */
		public SceneView view() {
			return this.view;
		}

		/**
		 * The pass of the view the scope draws into.
		 * @return the pass
		 */
		public ViewPass pass() {
			return this.pass;
		}

		/** End the scope: the scope that was open before it, if any, is the current one again (and drawn on again). */
		@Override
		public void close() {
			if (this.closed) {
				return;
			}
			this.closed = true;
			this.shapes.end();
			ViewShapes.current = this.outer;
			if (this.outer != null) {
				this.outer.begin();
			}
		}

		private void begin() {
			this.shapes.begin(this.pass, this.view.projection(), this.view.camera().getConvertionMatrix());
		}
	}

	private ViewShapes() {
	}

	/**
	 * A drawer of shapes. It holds nothing: it draws into the scope open when it is called.
	 * @return the drawer
	 */
	public static ViewShapes create() {
		return new ViewShapes();
	}

	/**
	 * Open the scope of a view: the shapes drawn until it is closed go into {@code pass}, seen through the projection of the
	 * view (in [-1, 1], converted once) and the matrix of its camera. Meant for the owner of the view, around the drawing of its
	 * overlay ({@code Ege3DSceneWidget.onDraw}); one {@link ShapeRenderer} serves one owner for the life of its device.
	 * @param shapes the renderer of the owner of the view
	 * @param pass the pass of the view
	 * @param view the view: its projection (none draws nothing, with a warning) and its camera
	 * @return the scope, to close
	 */
	public static Scope open(final ShapeRenderer shapes, final ViewPass pass, final SceneView view) {
		final Scope scope = new Scope(shapes, pass, view, ViewShapes.current);
		scope.begin();
		ViewShapes.current = scope;
		return scope;
	}

	/**
	 * The view of the scope that is open: what the labels of the editors read their camera from.
	 * @return the view, null outside a scope
	 */
	public static SceneView view() {
		final Scope scope = ViewShapes.current;
		return scope == null ? null : scope.view;
	}

	/**
	 * Draw triangles in the world (no transformation).
	 * @param vertices three corners for each triangle
	 * @param color the colour, blended when its alpha is under 1
	 * @param updateDepthBuffer whether the depth is written (with the test only)
	 * @param depthtest whether the depth test applies
	 */
	public void draw(final List<Vector3f> vertices, final Color color, final boolean updateDepthBuffer, final boolean depthtest) {
		triangles(vertices, color, Matrix4f.IDENTITY, updateDepthBuffer, depthtest);
	}

	/**
	 * Draw triangles.
	 * @param vertices three corners for each triangle, in the space of {@code transformationMatrix}
	 * @param color the colour, blended when its alpha is under 1
	 * @param transformationMatrix the place of the shape in the world
	 * @param updateDepthBuffer whether the depth is written (with the test only)
	 * @param depthtest whether the depth test applies
	 */
	public void draw(final List<Vector3f> vertices, final Color color, final Matrix4f transformationMatrix, final boolean updateDepthBuffer,
			final boolean depthtest) {
		triangles(vertices, color, transformationMatrix, updateDepthBuffer, depthtest);
	}

	/**
	 * Draw a capsule along {@code z}, tested and written.
	 * @param radius the radius
	 * @param size the length of the cylinder between the two half spheres
	 * @param lats the bands of latitude (cut to an even number)
	 * @param longs the sectors of longitude
	 * @param transformationMatrix the place in the world
	 * @param tmpColor the colour
	 */
	public void drawCapsule(final float radius, final float size, final int lats, final int longs, final Matrix4f transformationMatrix,
			final Color tmpColor) {
		triangles(ShapeGeometry.capsule(radius, size, lats, longs), tmpColor, transformationMatrix, true, true);
	}

	/**
	 * Draw a cone along {@code z}, tested and written.
	 * @param radius the radius of the base
	 * @param size the height
	 * @param lats not read
	 * @param longs the sectors of longitude
	 * @param transformationMatrix the place in the world
	 * @param tmpColor the colour
	 */
	public void drawCone(final float radius, final float size, final int lats, final int longs, final Matrix4f transformationMatrix,
			final Color tmpColor) {
		triangles(ShapeGeometry.cone(radius, size, longs), tmpColor, transformationMatrix, true, true);
	}

	/**
	 * Draw the edges of a box.
	 * @param min the corner of the smallest coordinates
	 * @param max the corner of the largest coordinates
	 * @param color the colour
	 * @param transformationMatrix the place in the world
	 * @param updateDepthBuffer whether the depth is written (with the test only)
	 * @param depthtest whether the depth test applies
	 */
	public void drawCubeLine(final Vector3f min, final Vector3f max, final Color color, final Matrix4f transformationMatrix,
			final boolean updateDepthBuffer, final boolean depthtest) {
		drawLine(ShapeGeometry.cubeLine(min, max), color, transformationMatrix, updateDepthBuffer, depthtest);
	}

	/**
	 * Draw a cylinder along {@code z}, tested and written.
	 * @param radius the radius
	 * @param size the length
	 * @param lats not read
	 * @param longs the sectors of longitude
	 * @param transformationMatrix the place in the world
	 * @param tmpColor the colour
	 */
	public void drawCylinder(final float radius, final float size, final int lats, final int longs, final Matrix4f transformationMatrix,
			final Color tmpColor) {
		drawCylinder(radius, size, lats, longs, transformationMatrix, tmpColor, true, true);
	}

	/**
	 * Draw a cylinder along {@code z}.
	 * @param radius the radius
	 * @param size the length
	 * @param lats not read
	 * @param longs the sectors of longitude
	 * @param transformationMatrix the place in the world
	 * @param tmpColor the colour
	 * @param updateDepthBuffer whether the depth is written (with the test only)
	 * @param depthtest whether the depth test applies
	 */
	public void drawCylinder(final float radius, final float size, final int lats, final int longs, final Matrix4f transformationMatrix,
			final Color tmpColor, final boolean updateDepthBuffer, final boolean depthtest) {
		triangles(ShapeGeometry.cylinder(radius, size, longs), tmpColor, transformationMatrix, updateDepthBuffer, depthtest);
	}

	/**
	 * Draw lines, a pair of vertices for each segment.
	 * @param vertices the ends of the segments, in the space of {@code transformationMatrix}
	 * @param color the colour, blended when its alpha is under 1
	 * @param transformationMatrix the place in the world
	 * @param updateDepthBuffer whether the depth is written (with the test only)
	 * @param depthtest whether the depth test applies
	 */
	public void drawLine(final List<Vector3f> vertices, final Color color, final Matrix4f transformationMatrix,
			final boolean updateDepthBuffer, final boolean depthtest) {
		if (vertices.isEmpty()) {
			return;
		}
		final ShapeRenderer shapes = shapes();
		if (shapes != null) {
			shapes.lines(vertices, color, transformationMatrix, depthtest, updateDepthBuffer);
		}
	}

	/**
	 * Draw a sphere along {@code z}, tested and written.
	 * @param radius the radius
	 * @param lats the bands of latitude
	 * @param longs the sectors of longitude
	 * @param transformationMatrix the place in the world
	 * @param tmpColor the colour
	 */
	public void drawSphere(final float radius, final int lats, final int longs, final Matrix4f transformationMatrix, final Color tmpColor) {
		triangles(ShapeGeometry.sphere(radius, lats, longs), tmpColor, transformationMatrix, true, true);
	}

	/**
	 * Draw a box of half sizes {@code size} around the origin, tested and written.
	 * @param size the half sizes
	 * @param transformationMatrix the place in the world
	 * @param tmpColor the colour
	 */
	public void drawSquare(final Vector3f size, final Matrix4f transformationMatrix, final Color tmpColor) {
		triangles(ShapeGeometry.square(size), tmpColor, transformationMatrix, true, true);
	}

	/**
	 * Draw one triangle, tested and written.
	 * @param p1 the first corner
	 * @param p2 the second corner
	 * @param p3 the third corner
	 * @param transformationMatrix the place in the world
	 * @param tmpColor the colour
	 */
	public void drawTriangle(final Vector3f p1, final Vector3f p2, final Vector3f p3, final Matrix4f transformationMatrix,
			final Color tmpColor) {
		triangles(ShapeGeometry.triangle(p1, p2, p3), tmpColor, transformationMatrix, true, true);
	}

	/**
	 * Draw the triangles of an indexed mesh, lifted by 0.1 along {@code z}, tested and written.
	 * @param vertex the corners
	 * @param indice three indices for each triangle
	 * @param transformationMatrix the place in the world
	 * @param tmpColor the colour
	 */
	public void drawTriangles(final List<Vector3f> vertex, final List<Integer> indice, final Matrix4f transformationMatrix,
			final Color tmpColor) {
		drawTriangles(vertex, indice, transformationMatrix, tmpColor, ViewShapes.MESH_OFFSET);
	}

	/**
	 * Draw the triangles of an indexed mesh, each corner moved by {@code offset}, tested and written.
	 * @param vertex the corners
	 * @param indice three indices for each triangle
	 * @param transformationMatrix the place in the world
	 * @param tmpColor the colour
	 * @param offset what is added to each corner
	 */
	public void drawTriangles(final List<Vector3f> vertex, final List<Integer> indice, final Matrix4f transformationMatrix,
			final Color tmpColor, final Vector3f offset) {
		triangles(ShapeGeometry.triangles(vertex, indice, offset), tmpColor, transformationMatrix, true, true);
	}

	private void triangles(final List<Vector3f> vertices, final Color color, final Matrix4f transformationMatrix,
			final boolean updateDepthBuffer, final boolean depthtest) {
		if (vertices.isEmpty()) {
			return;
		}
		final ShapeRenderer shapes = shapes();
		if (shapes != null) {
			shapes.triangles(vertices, color, transformationMatrix, depthtest, updateDepthBuffer);
		}
	}

	/** The renderer of the open scope; null, with one warning, outside one. */
	private static ShapeRenderer shapes() {
		final Scope scope = ViewShapes.current;
		if (scope == null) {
			if (!ViewShapes.warned) {
				ViewShapes.warned = true;
				ViewShapes.LOGGER.warn("A shape of the view is drawn outside the scope of a view (Ege3DSceneWidget.onDrawScene): not drawn");
			}
			return null;
		}
		return scope.shapes;
	}
}
