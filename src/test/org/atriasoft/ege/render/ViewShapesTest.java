package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.atriasoft.ege.Ege;
import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.render.ShapeRenderer.Blend;
import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.CompareFunc;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.UniformRef;
import org.atriasoft.gale.render.nil.NullDevice;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * {@link ViewShapes} on the null device (lot R4.6b of gale/doc/RENDER_R4_EDITORS.md section 2.1): each shape is one draw whose
 * topology, vertices, colour, transformation and pipeline (the depth test, the depth write and the blend) are the ones its flags ask for;
 * the scope that is open decides where the shapes go, and outside a scope nothing is drawn, with one warning.
 */
class ViewShapesTest {
	private static final ValueLayout.OfFloat FLOAT = ValueLayout.JAVA_FLOAT_UNALIGNED;
	private static final Matrix4f PROJECTION = Matrix4f.createMatrixPerspective(1.2f, 1.5f, 0.5f, 400f);
	private static final Matrix4f PLACE = Matrix4f.createMatrixTranslate(new Vector3f(1.5f, -2.25f, 3.0f));
	private static final Color OPAQUE = new Color(0.25f, 0.5f, 0.75f, 1.0f);
	private static final Color TRANSLUCENT = new Color(0.5f, 0.25f, 0.125f, 0.35f);
	private static final List<Vector3f> CORNERS = List.of(new Vector3f(0, 0, 0), new Vector3f(1, 0, 0), new Vector3f(1, 1, 0.5f),
			new Vector3f(0, 1, 0.25f));
	private static final List<Integer> INDICES = List.of(0, 1, 2, 0, 2, 3);

	/**
	 * One shape of the view and what its draw is: the topology, the depth test, the depth write, the vertices and the matrix that
	 * reach the shape renderer.
	 */
	private record Shape(String name, Consumer<ViewShapes> draw, Topology topology, boolean depthTest, boolean depthWrite, int vertices,
			Matrix4f transform) {
	}

	@BeforeAll
	static void libraries() {
		Gale.init();
		Ege.init();
	}

	private static List<Shape> shapes(final Color color) {
		final Vector3f min = new Vector3f(-1, -2, -3);
		final Vector3f max = new Vector3f(4, 5, 6);
		final Matrix4f place = ViewShapesTest.PLACE;
		final List<Vector3f> triangle = ViewShapesTest.CORNERS.subList(0, 3);
		return List.of(
				new Shape("draw", v -> v.draw(triangle, color, false, true), Topology.TRIANGLES, true, false, 3, Matrix4f.IDENTITY),
				new Shape("draw written", v -> v.draw(triangle, color, true, true), Topology.TRIANGLES, true, true, 3, Matrix4f.IDENTITY),
				new Shape("draw untested", v -> v.draw(triangle, color, true, false), Topology.TRIANGLES, false, false, 3, Matrix4f.IDENTITY),
				new Shape("draw placed", v -> v.draw(triangle, color, place, false, true), Topology.TRIANGLES, true, false, 3, place),
				new Shape("drawLine", v -> v.drawLine(ViewShapesTest.CORNERS, color, place, false, true), Topology.LINES, true, false, 4, place),
				new Shape("drawLine written", v -> v.drawLine(ViewShapesTest.CORNERS, color, place, true, true), Topology.LINES, true, true, 4, place),
				new Shape("drawCubeLine", v -> v.drawCubeLine(min, max, color, place, false, true), Topology.LINES, true, false, 24, place),
				new Shape("drawSphere", v -> v.drawSphere(0.8f, 8, 12, place, color), Topology.TRIANGLES, true, true, 6 * 9 * 12, place),
				// 7 latitudes are cut to 6: 3 bands for each half sphere and one more below, and the side
				new Shape("drawCapsule", v -> v.drawCapsule(0.4f, 1.5f, 7, 10, place, color), Topology.TRIANGLES, true, true, 6 * 10 * 8, place),
				new Shape("drawCone", v -> v.drawCone(0.5f, 2.0f, 4, 16, place, color), Topology.TRIANGLES, true, true, 6 * 16, place),
				new Shape("drawCylinder", v -> v.drawCylinder(0.5f, 2.0f, 4, 16, place, color), Topology.TRIANGLES, true, true, 12 * 16, place),
				new Shape("drawCylinder unwritten", v -> v.drawCylinder(0.5f, 2.0f, 4, 16, place, color, false, true), Topology.TRIANGLES, true, false,
						12 * 16, place),
				new Shape("drawSquare", v -> v.drawSquare(new Vector3f(1, 2, 3), place, color), Topology.TRIANGLES, true, true, 36, place),
				new Shape("drawTriangle", v -> v.drawTriangle(new Vector3f(0, 0, 0), new Vector3f(1, 0, 0), new Vector3f(0, 0, 1), place, color),
						Topology.TRIANGLES, true, true, 3, place),
				new Shape("drawTriangles", v -> v.drawTriangles(ViewShapesTest.CORNERS, ViewShapesTest.INDICES, place, color), Topology.TRIANGLES, true,
						true, 6, place),
				new Shape("drawTriangles offset", v -> v.drawTriangles(ViewShapesTest.CORNERS, ViewShapesTest.INDICES, place, color, new Vector3f(0, 1, 0)),
						Topology.TRIANGLES, true, true, 6, place));
	}

	private static float push(final ShapeRenderer shapes, final String name, final int index) {
		final UniformRef ref = shapes.program().uniform(name);
		assertFalse(ref.isAbsent(), name);
		return shapes.pushData().data().get(ViewShapesTest.FLOAT, ref.offset() + 4L * index);
	}

	private static SceneView view() {
		return new SceneView("default", new Camera(), ViewShapesTest.PROJECTION, new PixelRect(0, 0, 320, 200));
	}

	@Test
	void everyShapeIsOneDrawWithTheStateItsFlagsAskFor() {
		for (final Color color : List.of(ViewShapesTest.OPAQUE, ViewShapesTest.TRANSLUCENT)) {
			for (final Shape shape : ViewShapesTest.shapes(color)) {
				final String what = shape.name() + " alpha " + color.a();
				final NullDevice device = new NullDevice();
				final ShapeRenderer shapes = new ShapeRenderer();
				try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
					try (ViewShapes.Scope scope = ViewShapes.open(shapes, pass, ViewShapesTest.view())) {
						shape.draw().accept(ViewShapes.create());
					}
				}
				assertEquals(1, device.drawCalls(), what + ": one draw");
				assertEquals(shape.vertices(), device.drawnVertexCount(), what + ": the vertices");
				assertEquals(1, shapes.pipelineCount(), what);
				// the state of the pipeline: tested (written only when asked with the test), blended as its colour asks
				final PipelineState state = shapes.pipelineStateOf(shape.topology(), shape.depthTest(), shape.depthWrite(),
						color.a() < 1.0f ? Blend.ALPHA : Blend.OPAQUE);
				assertNotNull(state, what + ": the pipeline of the state of the draw");
				assertEquals(new DepthState(shape.depthTest(), shape.depthWrite(), CompareFunc.LESS), state.depth(), what);
				assertEquals(color.a() < 1.0f ? BlendState.ALPHA : BlendState.OPAQUE, state.blend(), what);
				// the colour and the transformation of the push constants
				assertEquals(color.r(), ViewShapesTest.push(shapes, "in_colors", 0), what);
				assertEquals(color.g(), ViewShapesTest.push(shapes, "in_colors", 1), what);
				assertEquals(color.b(), ViewShapesTest.push(shapes, "in_colors", 2), what);
				assertEquals(shape.transform().a1(), ViewShapesTest.push(shapes, "in_matrixTransformation", 0), what);
				assertEquals(shape.transform().a4(), ViewShapesTest.push(shapes, "in_matrixTransformation", 3), what);
				shapes.release();
			}
		}
	}

	@Test
	void theViewAndItsCameraAreTheOnesOfTheScope() {
		final NullDevice device = new NullDevice();
		final ShapeRenderer shapes = new ShapeRenderer();
		final Camera camera = new Camera();
		camera.setPosition(new Vector3f(3, 4, 5));
		camera.setPitch(0.7f);
		final SceneView view = new SceneView("default", camera, ViewShapesTest.PROJECTION, new PixelRect(0, 0, 320, 200));
		assertNull(ViewShapes.view(), "no scope");
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			try (ViewShapes.Scope scope = ViewShapes.open(shapes, pass, view)) {
				assertSame(view, ViewShapes.view());
				assertSame(view, scope.view());
				assertSame(pass, scope.pass());
				ViewShapes.create().drawTriangle(new Vector3f(0, 0, 0), new Vector3f(1, 0, 0), new Vector3f(0, 1, 0), null, ViewShapesTest.OPAQUE);
			}
		}
		assertNull(ViewShapes.view(), "the scope is closed");
		// the Draw block: the projection in [0, 1] and the matrix of the camera, as the shape renderer is given them
		final long projection = shapes.program().uniform("in_matrixProjection").offset();
		final long viewOffset = shapes.program().uniform("in_matrixView").offset();
		final float[] expectedProjection = ClipSpace.zeroToOne(ViewShapesTest.PROJECTION).asArrayTransposed();
		final float[] expectedView = camera.getConvertionMatrix().asArrayTransposed();
		for (int i = 0; i < 16; i++) {
			assertEquals(expectedProjection[i], shapes.drawData().data().get(ViewShapesTest.FLOAT, projection + 4L * i), "projection " + i);
			assertEquals(expectedView[i], shapes.drawData().data().get(ViewShapesTest.FLOAT, viewOffset + 4L * i), "view " + i);
		}
		shapes.release();
	}

	@Test
	void aScopeInsideAScopeGivesItsOuterOneBack() {
		final NullDevice device = new NullDevice();
		final ShapeRenderer outerShapes = new ShapeRenderer();
		final ShapeRenderer innerShapes = new ShapeRenderer();
		final SceneView outerView = ViewShapesTest.view();
		final SceneView innerView = ViewShapesTest.view();
		final ViewShapes shapes = ViewShapes.create();
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			try (ViewShapes.Scope outer = ViewShapes.open(outerShapes, pass, outerView)) {
				try (ViewShapes.Scope inner = ViewShapes.open(innerShapes, pass, innerView)) {
					assertSame(innerView, ViewShapes.view());
					shapes.drawLine(ViewShapesTest.CORNERS, ViewShapesTest.OPAQUE, null, true, true);
				}
				assertSame(outerView, ViewShapes.view(), "the outer scope is current again");
				shapes.drawLine(ViewShapesTest.CORNERS, ViewShapesTest.OPAQUE, null, true, true);
			}
		}
		assertEquals(1, innerShapes.drawCount());
		assertEquals(1, outerShapes.drawCount());
		assertNull(ViewShapes.view());
		outerShapes.release();
		innerShapes.release();
	}

	@Test
	void aScopeThatClosesTwiceLeavesTheOuterOneAlone() {
		final NullDevice device = new NullDevice();
		final ShapeRenderer shapes = new ShapeRenderer();
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			final ViewShapes.Scope scope = ViewShapes.open(shapes, pass, ViewShapesTest.view());
			scope.close();
			final ViewShapes.Scope next = ViewShapes.open(shapes, pass, ViewShapesTest.view());
			scope.close();
			assertSame(next.view(), ViewShapes.view(), "the first scope's second close did nothing");
			next.close();
		}
		assertNull(ViewShapes.view());
		shapes.release();
	}

	@Test
	void outsideAScopeNothingIsDrawnWithOneWarningForTheProcess() throws ReflectiveOperationException {
		// the warning is once for the process: another test may have used it
		final java.lang.reflect.Field warned = ViewShapes.class.getDeclaredField("warned");
		warned.setAccessible(true);
		warned.setBoolean(null, false);
		final NullDevice device = new NullDevice();
		final ShapeRenderer shapes = new ShapeRenderer();
		final ViewShapes drawer = ViewShapes.create();
		final Logger logger = (Logger) LoggerFactory.getLogger(ViewShapes.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			for (int i = 0; i < 3; i++) {
				drawer.drawSphere(1.0f, 4, 6, null, ViewShapesTest.OPAQUE);
				drawer.drawLine(ViewShapesTest.CORNERS, ViewShapesTest.OPAQUE, null, true, true);
			}
			assertEquals(1, appender.list.stream().filter(event -> event.getLevel() == Level.WARN).count(), "one warning, not one per shape");
			try (ViewShapes.Scope scope = ViewShapes.open(shapes, pass, ViewShapesTest.view())) {
				drawer.drawSphere(1.0f, 4, 6, null, ViewShapesTest.OPAQUE);
			}
			drawer.drawSphere(1.0f, 4, 6, null, ViewShapesTest.OPAQUE);
			assertFalse(pass.passCount() == 0 && device.drawCalls() == 0, "the one inside the scope was drawn");
		} finally {
			logger.detachAppender(appender);
		}
		assertEquals(1, device.drawCalls(), "only the draw inside the scope");
		assertEquals(1, appender.list.stream().filter(event -> event.getLevel() == Level.WARN).count(),
				"the draw after the scope does not warn again: once for the process, not once per frame");
		shapes.release();
	}

	@Test
	void aShapeWithoutVerticesDrawsNothing() {
		final NullDevice device = new NullDevice();
		final ShapeRenderer shapes = new ShapeRenderer();
		final ViewShapes drawer = ViewShapes.create();
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			try (ViewShapes.Scope scope = ViewShapes.open(shapes, pass, ViewShapesTest.view())) {
				drawer.draw(new ArrayList<>(), ViewShapesTest.OPAQUE, true, true);
				drawer.drawLine(new ArrayList<>(), ViewShapesTest.OPAQUE, null, true, true);
				drawer.drawTriangles(ViewShapesTest.CORNERS, List.of(), null, ViewShapesTest.OPAQUE);
				drawer.drawTriangles(ViewShapesTest.CORNERS, List.of(0, 1), null, ViewShapesTest.OPAQUE);
				assertFalse(pass.hasBegun(), "nothing was recorded");
			}
		}
		assertEquals(0, device.drawCalls());
		assertTrue(shapes.drawCount() == 0);
		shapes.release();
	}

	@Test
	void aViewWithoutProjectionDrawsNothing() {
		final NullDevice device = new NullDevice();
		final ShapeRenderer shapes = new ShapeRenderer();
		final SceneView legacy = new SceneView("default", new Camera(), null, null);
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			try (ViewShapes.Scope scope = ViewShapes.open(shapes, pass, legacy)) {
				ViewShapes.create().drawSphere(1.0f, 4, 6, null, ViewShapesTest.OPAQUE);
			}
		}
		assertEquals(0, device.drawCalls(), "a view without a projection draws no shape");
		shapes.release();
	}
}
