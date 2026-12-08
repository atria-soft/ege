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
import org.atriasoft.gale.resource.ResourceColored3DObject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * {@link ViewShapes} on the null device (lot R4.6b of gale/doc/RENDER_R4_EDITORS.md section 2.1): each shape of
 * {@code ResourceColored3DObject} is called on both, and the draw the shape renderer receives is the one the facade's object asked for
 * (the topology, the vertices, the colour, the transformation and the pipeline of the depth test, the depth write and the blend);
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

	/** One shape on the facade's object and on the shapes of the view. */
	private record Twin(String name, Consumer<ResourceColored3DObject> legacy, Consumer<ViewShapes> view) {
	}

	@BeforeAll
	static void libraries() {
		Gale.init();
		Ege.init();
	}

	private static List<Twin> twins(final Color color) {
		final Vector3f min = new Vector3f(-1, -2, -3);
		final Vector3f max = new Vector3f(4, 5, 6);
		return List.of(
				new Twin("draw", o -> o.draw(ViewShapesTest.CORNERS.subList(0, 3), color, false, true),
						v -> v.draw(ViewShapesTest.CORNERS.subList(0, 3), color, false, true)),
				new Twin("draw written", o -> o.draw(ViewShapesTest.CORNERS.subList(0, 3), color, true, true),
						v -> v.draw(ViewShapesTest.CORNERS.subList(0, 3), color, true, true)),
				new Twin("draw untested", o -> o.draw(ViewShapesTest.CORNERS.subList(0, 3), color, true, false),
						v -> v.draw(ViewShapesTest.CORNERS.subList(0, 3), color, true, false)),
				new Twin("draw placed", o -> o.draw(ViewShapesTest.CORNERS.subList(0, 3), color, ViewShapesTest.PLACE, false, true),
						v -> v.draw(ViewShapesTest.CORNERS.subList(0, 3), color, ViewShapesTest.PLACE, false, true)),
				new Twin("drawLine", o -> o.drawLine(ViewShapesTest.CORNERS, color, ViewShapesTest.PLACE, false, true),
						v -> v.drawLine(ViewShapesTest.CORNERS, color, ViewShapesTest.PLACE, false, true)),
				new Twin("drawLine written", o -> o.drawLine(ViewShapesTest.CORNERS, color, ViewShapesTest.PLACE, true, true),
						v -> v.drawLine(ViewShapesTest.CORNERS, color, ViewShapesTest.PLACE, true, true)),
				new Twin("drawCubeLine", o -> o.drawCubeLine(min, max, color, ViewShapesTest.PLACE, false, true),
						v -> v.drawCubeLine(min, max, color, ViewShapesTest.PLACE, false, true)),
				new Twin("drawSphere", o -> o.drawSphere(0.8f, 8, 12, ViewShapesTest.PLACE, color),
						v -> v.drawSphere(0.8f, 8, 12, ViewShapesTest.PLACE, color)),
				new Twin("drawCapsule", o -> o.drawCapsule(0.4f, 1.5f, 7, 10, ViewShapesTest.PLACE, color),
						v -> v.drawCapsule(0.4f, 1.5f, 7, 10, ViewShapesTest.PLACE, color)),
				new Twin("drawCone", o -> o.drawCone(0.5f, 2.0f, 4, 16, ViewShapesTest.PLACE, color),
						v -> v.drawCone(0.5f, 2.0f, 4, 16, ViewShapesTest.PLACE, color)),
				new Twin("drawCylinder", o -> o.drawCylinder(0.5f, 2.0f, 4, 16, ViewShapesTest.PLACE, color),
						v -> v.drawCylinder(0.5f, 2.0f, 4, 16, ViewShapesTest.PLACE, color)),
				new Twin("drawCylinder unwritten", o -> o.drawCylinder(0.5f, 2.0f, 4, 16, ViewShapesTest.PLACE, color, false, true),
						v -> v.drawCylinder(0.5f, 2.0f, 4, 16, ViewShapesTest.PLACE, color, false, true)),
				new Twin("drawSquare", o -> o.drawSquare(new Vector3f(1, 2, 3), ViewShapesTest.PLACE, color),
						v -> v.drawSquare(new Vector3f(1, 2, 3), ViewShapesTest.PLACE, color)),
				new Twin("drawTriangle", o -> o.drawTriangle(new Vector3f(0, 0, 0), new Vector3f(1, 0, 0), new Vector3f(0, 0, 1),
						ViewShapesTest.PLACE, color),
						v -> v.drawTriangle(new Vector3f(0, 0, 0), new Vector3f(1, 0, 0), new Vector3f(0, 0, 1), ViewShapesTest.PLACE, color)),
				new Twin("drawTriangles", o -> o.drawTriangles(ViewShapesTest.CORNERS, ViewShapesTest.INDICES, ViewShapesTest.PLACE, color),
						v -> v.drawTriangles(ViewShapesTest.CORNERS, ViewShapesTest.INDICES, ViewShapesTest.PLACE, color)),
				new Twin("drawTriangles offset",
						o -> o.drawTriangles(ViewShapesTest.CORNERS, ViewShapesTest.INDICES, ViewShapesTest.PLACE, color, new Vector3f(0, 1, 0)),
						v -> v.drawTriangles(ViewShapesTest.CORNERS, ViewShapesTest.INDICES, ViewShapesTest.PLACE, color, new Vector3f(0, 1, 0))));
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
	void everyShapeIsTheDrawTheFacadesObjectAskedFor() {
		for (final Color color : List.of(ViewShapesTest.OPAQUE, ViewShapesTest.TRANSLUCENT)) {
			for (final Twin twin : ViewShapesTest.twins(color)) {
				final Colored3DObjectCapture capture = Colored3DObjectCapture.make();
				twin.legacy().accept(capture);
				final Colored3DObjectCapture.Draw asked = capture.only();
				final String what = twin.name() + " alpha " + color.a();

				final NullDevice device = new NullDevice();
				final ShapeRenderer shapes = new ShapeRenderer();
				try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
					try (ViewShapes.Scope scope = ViewShapes.open(shapes, pass, ViewShapesTest.view())) {
						twin.view().accept(ViewShapes.create());
					}
				}
				assertEquals(1, device.drawCalls(), what + ": one draw");
				assertEquals(asked.vertices().size(), device.drawnVertexCount(), what + ": the vertices");
				assertEquals(1, shapes.pipelineCount(), what);
				// the state of the pipeline: tested (written only when the object wrote), blended as its colour asks
				final boolean write = asked.depthtest() && asked.updateDepthBuffer();
				final PipelineState state = shapes.pipelineStateOf(asked.line() ? Topology.LINES : Topology.TRIANGLES, asked.depthtest(), write,
						color.a() < 1.0f ? Blend.ALPHA : Blend.OPAQUE);
				assertNotNull(state, what + ": the pipeline of the state the object had");
				assertEquals(new DepthState(asked.depthtest(), write, CompareFunc.LESS), state.depth(), what);
				assertEquals(color.a() < 1.0f ? BlendState.ALPHA : BlendState.OPAQUE, state.blend(), what);
				// the colour and the transformation of the push constants
				assertEquals(color.r(), ViewShapesTest.push(shapes, "in_colors", 0), what);
				assertEquals(color.g(), ViewShapesTest.push(shapes, "in_colors", 1), what);
				assertEquals(color.b(), ViewShapesTest.push(shapes, "in_colors", 2), what);
				assertEquals(asked.transform().a1(), ViewShapesTest.push(shapes, "in_matrixTransformation", 0), what);
				assertEquals(asked.transform().a4(), ViewShapesTest.push(shapes, "in_matrixTransformation", 3), what);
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
		// the Draw block: the projection in [0, 1] and the matrix of the camera, as bridgeToFacade gave them to the facade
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
