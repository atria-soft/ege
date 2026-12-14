package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.ValueLayout;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.atriasoft.ege.Ege;
import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.render.BlendFactor;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.CompareFunc;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.TransientSlice;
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
 * The debug shapes through gale's render API on the null device (lot R4.3f): the native program of the build ({@code shapeNative},
 * its real reflection), the vertices in the ring of the frame, one pipeline per topology and state, the push constants (the
 * transformation and the colour), the Draw block, and what is not drawn.
 */
class ShapeRendererTest {
	private static final ValueLayout.OfFloat FLOAT = ValueLayout.JAVA_FLOAT_UNALIGNED;
	private static final Matrix4f PROJECTION = Matrix4f.createMatrixPerspective(1.2f, 1.5f, 0.5f, 400f);
	private static final List<Vector3f> SEGMENT = List.of(new Vector3f(0, 0, 0), new Vector3f(1, 2, 3));
	private static final List<Vector3f> TRIANGLE = List.of(new Vector3f(0, 0, 0), new Vector3f(1, 0, 0), new Vector3f(0, 1, 0));

	@BeforeAll
	static void libraries() {
		Gale.init();
		Ege.init();
	}

	private static float push(final ShapeRenderer shapes, final String name, final int index) {
		final UniformRef ref = shapes.program().uniform(name);
		assertFalse(ref.isAbsent(), name);
		return shapes.pushData().data().get(ShapeRendererTest.FLOAT, ref.offset() + 4L * index);
	}

	@Test
	void aLineAndATriangleGoIntoThePassOfTheView() {
		final NullDevice device = new NullDevice();
		final ShapeRenderer shapes = new ShapeRenderer();
		final Matrix4f transform = Matrix4f.createMatrixTranslate(new Vector3f(1, 2, 3));
		try (Frame frame = device.beginFrame()) {
			try (ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
				shapes.begin(pass, ShapeRendererTest.PROJECTION, Matrix4f.IDENTITY);
				assertTrue(shapes.lines(ShapeRendererTest.SEGMENT, new Color(1f, 1f, 0f, 1f), transform, true, false));
				assertTrue(shapes.triangles(ShapeRendererTest.TRIANGLE, new Color(1f, 0f, 0f, 1f), Matrix4f.IDENTITY, true, true));
				shapes.end();
				assertEquals(1, pass.passCount(), "one pass for both");
			}
		}
		assertEquals(2, device.drawCalls());
		assertEquals(5, device.drawnVertexCount(), "2 vertices of the line, 3 of the triangle");
		assertEquals(2, shapes.drawCount());
		assertEquals(2, shapes.pipelineCount(), "one pipeline per topology");
		shapes.release();
	}

	@Test
	void theColourAndTheTransformationAreThePushConstants() {
		final NullDevice device = new NullDevice();
		final ShapeRenderer shapes = new ShapeRenderer();
		final Matrix4f transform = Matrix4f.createMatrixTranslate(new Vector3f(1, 2, 3));
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			shapes.begin(pass, ShapeRendererTest.PROJECTION, Matrix4f.IDENTITY);
			assertTrue(shapes.lines(ShapeRendererTest.SEGMENT, new Color(0.25f, 0.5f, 0.75f, 1f), transform, true, false));
			shapes.end();
		}
		assertEquals(0.25f, ShapeRendererTest.push(shapes, "in_colors", 0));
		assertEquals(0.5f, ShapeRendererTest.push(shapes, "in_colors", 1));
		assertEquals(0.75f, ShapeRendererTest.push(shapes, "in_colors", 2));
		assertEquals(transform.a1(), ShapeRendererTest.push(shapes, "in_matrixTransformation", 0));
		assertEquals(transform.a4(), ShapeRendererTest.push(shapes, "in_matrixTransformation", 3));
		shapes.release();
	}

	@Test
	void aDebugLineIsTestedUnwrittenAndOpaqueAndOneStateIsOnePipeline() {
		final NullDevice device = new NullDevice();
		final ShapeRenderer shapes = new ShapeRenderer();
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			shapes.begin(pass, ShapeRendererTest.PROJECTION, Matrix4f.IDENTITY);
			// the debug line of scene-check: tested, not written, opaque
			assertTrue(shapes.lines(ShapeRendererTest.SEGMENT, new Color(1f, 1f, 0f, 1f), null, true, false));
			assertTrue(shapes.lines(ShapeRendererTest.SEGMENT, new Color(1f, 0f, 1f, 1f), null, true, false));
			assertEquals(1, shapes.pipelineCount(), "the same state, the same pipeline");
			// a translucent colour blends, a shape that does not test does not write either
			assertTrue(shapes.triangles(ShapeRendererTest.TRIANGLE, new Color(1f, 0f, 0f, 0.5f), null, false, true));
			assertEquals(2, shapes.pipelineCount());
			shapes.end();
		}
		// a tested, unwritten, opaque, uncullable line (the differences with the old draw are listed in gale/doc/RENDER_R4.md section 3.6)
		final PipelineState opaque = shapes.pipelineStateOf(Topology.LINES, true, false, ShapeRenderer.Blend.OPAQUE);
		assertEquals(new DepthState(true, false, CompareFunc.LESS), opaque.depth());
		assertEquals(BlendState.OPAQUE, opaque.blend());
		assertEquals(CullMode.NONE, opaque.raster().cull());
		final PipelineState translucent = shapes.pipelineStateOf(Topology.TRIANGLES, false, false, ShapeRenderer.Blend.ALPHA);
		assertEquals(new DepthState(false, false, CompareFunc.LESS), translucent.depth());
		assertEquals(BlendState.ALPHA, translucent.blend());
		shapes.release();
	}

	@Test
	void aFadedShapeIsBlendedByTheConstantAlphaOfItsGroup() {
		final NullDevice device = new NullDevice();
		final ShapeRenderer shapes = new ShapeRenderer();
		final List<String> log = new ArrayList<>();
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, PassLog.wrap(frame, log), new PixelRect(0, 0, 320, 200))) {
			shapes.begin(pass, ShapeRendererTest.PROJECTION, Matrix4f.IDENTITY);
			// the glows of the combat: a group of two segments at 0.25, a group of a triangle at 0.75, then an opaque one
			assertTrue(shapes.fadedLines(ShapeRendererTest.SEGMENT, new Color(1f, 0.5f, 0f, 1f), null, true, false, 0.25f));
			assertTrue(shapes.fadedLines(ShapeRendererTest.SEGMENT, new Color(1f, 0.5f, 0f, 1f), null, true, false, 0.25f));
			assertTrue(shapes.fadedTriangles(ShapeRendererTest.TRIANGLE, new Color(0f, 1f, 0f, 1f), null, true, false, 0.75f));
			assertTrue(shapes.lines(ShapeRendererTest.SEGMENT, new Color(1f, 1f, 0f, 1f), null, true, false));
			// the same group again after the opaque one: its constant is set again, whatever the draw before left
			assertTrue(shapes.fadedLines(ShapeRendererTest.SEGMENT, new Color(1f, 0.5f, 0f, 1f), null, true, false, 0.25f));
			shapes.end();
		}
		assertEquals(List.of("pipeline", "blendConstant 0.0 0.0 0.0 0.25", "draw 2", "pipeline", "blendConstant 0.0 0.0 0.0 0.25", "draw 2",
				"pipeline", "blendConstant 0.0 0.0 0.0 0.75", "draw 3", "pipeline", "draw 2", "pipeline", "blendConstant 0.0 0.0 0.0 0.25", "draw 2"),
				log, "a constant before each faded draw (the colour and the alpha of the blend are 0, 0, 0, alpha), none for the others");
		assertEquals(3, shapes.pipelineCount(), "faded lines, faded triangles, opaque lines: one pipeline each, whatever the alpha");
		assertEquals(5, device.drawCalls());
		shapes.release();
	}

	@Test
	void theFadeHasTheFactorsOfGlBlendFuncOnTheColourAndOnTheAlpha() {
		final NullDevice device = new NullDevice();
		final ShapeRenderer shapes = new ShapeRenderer();
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			shapes.begin(pass, ShapeRendererTest.PROJECTION, Matrix4f.IDENTITY);
			assertTrue(shapes.fadedLines(ShapeRendererTest.SEGMENT, new Color(1f, 1f, 1f, 1f), null, true, false, 0.5f));
			shapes.end();
		}
		final BlendState blend = shapes.pipelineStateOf(Topology.LINES, true, false, ShapeRenderer.Blend.CONSTANT_ALPHA).blend();
		assertEquals(BlendState.CONSTANT_ALPHA, blend);
		assertTrue(blend.enabled());
		assertEquals(BlendFactor.CONSTANT_ALPHA, blend.srcColor());
		assertEquals(BlendFactor.ONE_MINUS_CONSTANT_ALPHA, blend.dstColor());
		assertEquals(BlendFactor.CONSTANT_ALPHA, blend.srcAlpha(), "glBlendFunc is the same pair for the alpha channel: the images compare four channels");
		assertEquals(BlendFactor.ONE_MINUS_CONSTANT_ALPHA, blend.dstAlpha());
		shapes.release();
	}

	@Test
	void aFadedShapeTestsWithoutWritingOrDoesNeither() {
		final NullDevice device = new NullDevice();
		final ShapeRenderer shapes = new ShapeRenderer();
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			shapes.begin(pass, ShapeRendererTest.PROJECTION, Matrix4f.IDENTITY);
			// the world glows: tested, never written
			assertTrue(shapes.fadedTriangles(ShapeRendererTest.TRIANGLE, new Color(1f, 0f, 0f, 1f), null, true, false, 0.5f));
			// the flashes of the first person: not tested, so not written either, whatever depthWrite says
			assertTrue(shapes.fadedTriangles(ShapeRendererTest.TRIANGLE, new Color(1f, 0f, 0f, 1f), null, false, true, 0.5f));
			// a faded shape that writes (a tested overlay of the map lab)
			assertTrue(shapes.fadedLines(ShapeRendererTest.SEGMENT, new Color(1f, 0f, 0f, 1f), null, true, true, 0.5f));
			shapes.end();
		}
		assertEquals(new DepthState(true, false, CompareFunc.LESS),
				shapes.pipelineStateOf(Topology.TRIANGLES, true, false, ShapeRenderer.Blend.CONSTANT_ALPHA).depth());
		assertEquals(new DepthState(false, false, CompareFunc.LESS),
				shapes.pipelineStateOf(Topology.TRIANGLES, false, true, ShapeRenderer.Blend.CONSTANT_ALPHA).depth());
		assertEquals(new DepthState(true, true, CompareFunc.LESS),
				shapes.pipelineStateOf(Topology.LINES, true, true, ShapeRenderer.Blend.CONSTANT_ALPHA).depth());
		assertEquals(3, shapes.pipelineCount());
		assertEquals(CullMode.NONE, shapes.pipelineStateOf(Topology.LINES, true, true, ShapeRenderer.Blend.CONSTANT_ALPHA).raster().cull());
		shapes.release();
	}

	@Test
	void theConstantIsAnAlpha() {
		final ShapeRenderer shapes = new ShapeRenderer();
		assertThrows(IllegalArgumentException.class,
				() -> shapes.fadedLines(ShapeRendererTest.SEGMENT, new Color(1f, 1f, 1f, 1f), null, true, false, 1.5f));
		assertThrows(IllegalArgumentException.class,
				() -> shapes.fadedTriangles(ShapeRendererTest.TRIANGLE, new Color(1f, 1f, 1f, 1f), null, true, false, Float.NaN));
		assertThrows(IllegalArgumentException.class,
				() -> shapes.fadedLines(ShapeRendererTest.SEGMENT, new Color(1f, 1f, 1f, 1f), null, true, false, -0.1f));
	}

	/** The projection and the view of the Draw block, as the last shape left them: 16 floats each. */
	private static float[] drawBlock(final ShapeRenderer shapes) {
		final float[] values = new float[32];
		final long projection = shapes.program().uniform("in_matrixProjection").offset();
		final long view = shapes.program().uniform("in_matrixView").offset();
		for (int i = 0; i < 16; i++) {
			values[i] = shapes.drawData().data().get(ShapeRendererTest.FLOAT, projection + 4L * i);
			values[16 + i] = shapes.drawData().data().get(ShapeRendererTest.FLOAT, view + 4L * i);
		}
		return values;
	}

	@Test
	void theProjectionIsConvertedAndWrittenOncePerBeginAndFollowsEachBegin() {
		final NullDevice device = new NullDevice();
		final ShapeRenderer shapes = new ShapeRenderer();
		final Matrix4f other = Matrix4f.createMatrixPerspective(0.9f, 2.0f, 0.1f, 100f);
		final Matrix4f moved = Matrix4f.createMatrixTranslate(new Vector3f(4, 5, 6));
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			shapes.begin(pass, ShapeRendererTest.PROJECTION, Matrix4f.IDENTITY);
			assertTrue(shapes.triangles(ShapeRendererTest.TRIANGLE, new Color(1f, 0f, 0f, 1f), null, true, true));
			final float[] first = ShapeRendererTest.drawBlock(shapes);
			assertArrayEquals(ClipSpace.zeroToOne(ShapeRendererTest.PROJECTION).asArrayTransposed(), Arrays.copyOf(first, 16),
					"the projection of the Draw block is in [0, 1]");
			// the other groups of the view find the block written: the same values, whatever their state
			assertTrue(shapes.lines(ShapeRendererTest.SEGMENT, new Color(0f, 1f, 0f, 1f), null, false, false));
			assertTrue(shapes.fadedTriangles(ShapeRendererTest.TRIANGLE, new Color(0f, 0f, 1f, 1f), null, true, false, 0.5f));
			assertEquals(Arrays.toString(first), Arrays.toString(ShapeRendererTest.drawBlock(shapes)));
			shapes.end();
			// a new begin: the new projection and the new view reach the block with its first shape
			shapes.begin(pass, other, moved);
			assertTrue(shapes.triangles(ShapeRendererTest.TRIANGLE, new Color(1f, 0f, 0f, 1f), null, true, true));
			final float[] second = ShapeRendererTest.drawBlock(shapes);
			assertArrayEquals(ClipSpace.zeroToOne(other).asArrayTransposed(), Arrays.copyOf(second, 16));
			assertArrayEquals(moved.asArrayTransposed(), Arrays.copyOfRange(second, 16, 32), "the view of the second begin");
			assertFalse(Arrays.equals(first, second));
			shapes.end();
		}
		shapes.release();
	}

	/** The floats of the vertices a shape wrote into the ring of the frame, read from the slices the frame served. */
	private static float[] ringOf(final NullDevice device, final boolean fromFloats, final float[] corners) {
		final List<TransientSlice> served = new ArrayList<>();
		try (Frame real = device.beginFrame()) {
			final Frame frame = (Frame) Proxy.newProxyInstance(Frame.class.getClassLoader(), new Class<?>[] { Frame.class },
					(proxy, method, args) -> {
						try {
							final Object result = method.invoke(real, args);
							if (result instanceof TransientSlice slice && method.getName().equals("transientVertices")) {
								served.add(slice);
							}
							return result;
						} catch (final InvocationTargetException e) {
							throw e.getCause();
						}
					});
			final ShapeRenderer shapes = new ShapeRenderer();
			try (ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 64, 64))) {
				shapes.begin(pass, ShapeRendererTest.PROJECTION, Matrix4f.IDENTITY);
				final Color color = new Color(0.2f, 0.4f, 0.6f, 1f);
				if (fromFloats) {
					// more floats than drawn: only the first vertexCount corners count
					final float[] padded = Arrays.copyOf(corners, corners.length + 6);
					Arrays.fill(padded, corners.length, padded.length, 99f);
					assertTrue(shapes.fadedTriangles(padded, corners.length / 3, color, null, true, false, 0.5f));
				} else {
					final List<Vector3f> list = new ArrayList<>();
					for (int i = 0; i < corners.length; i += 3) {
						list.add(new Vector3f(corners[i], corners[i + 1], corners[i + 2]));
					}
					assertTrue(shapes.fadedTriangles(list, color, null, true, false, 0.5f));
				}
				shapes.end();
			}
			assertEquals(1, served.size());
			final float[] written = new float[corners.length];
			for (int i = 0; i < written.length; i++) {
				written[i] = served.get(0).memory().get(ShapeRendererTest.FLOAT, 4L * i);
			}
			assertEquals(corners.length / 3, device.drawnVertexCount());
			shapes.release();
			return written;
		}
	}

	@Test
	void theFloatsAndTheListWriteTheSameRingAndTheFloatsMakeNoVector() {
		final float[] corners = { 0f, 0f, 0f, 1f, 0f, -0.5f, 0f, 1.25f, 3f, -7f, 8f, 9f, 0.1f, 0.2f, 0.3f, 4f, 5f, 6f };
		final float[] fromList = ShapeRendererTest.ringOf(new NullDevice(), false, corners);
		final float[] fromFloats = ShapeRendererTest.ringOf(new NullDevice(), true, corners);
		assertArrayEquals(corners, fromList, "the list writes its corners");
		assertArrayEquals(fromList, fromFloats, "the floats write the same ring as the list");
	}

	@Test
	void theFloatsOfAShapeAreCheckedAndNoneIsNothing() {
		final NullDevice device = new NullDevice();
		final ShapeRenderer shapes = new ShapeRenderer();
		final Color color = new Color(1f, 0f, 0f, 1f);
		assertThrows(IllegalArgumentException.class, () -> shapes.fadedTriangles(new float[6], 3, color, null, true, false, 0.5f));
		assertThrows(IllegalArgumentException.class, () -> shapes.fadedTriangles(new float[6], -1, color, null, true, false, 0.5f));
		assertThrows(IllegalArgumentException.class, () -> shapes.fadedTriangles((float[]) null, 0, color, null, true, false, 0.5f));
		assertThrows(IllegalArgumentException.class, () -> shapes.fadedTriangles(new float[9], 3, color, null, true, false, 2f));
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 64, 64))) {
			shapes.begin(pass, ShapeRendererTest.PROJECTION, Matrix4f.IDENTITY);
			assertFalse(shapes.fadedTriangles(new float[9], 0, color, null, true, false, 0.5f), "no vertex");
			assertFalse(pass.hasBegun(), "nothing was recorded");
		}
		assertEquals(0, device.drawCalls());
		shapes.release();
	}

	@Test
	void theVerticesGoIntoTheRingOfTheFrameAndNoBufferIsMadePerFrame() {
		final NullDevice device = new NullDevice();
		final ShapeRenderer shapes = new ShapeRenderer();
		final int[] live = new int[4];
		long uploaded = -1;
		for (int i = 0; i < live.length; i++) {
			try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 64, 64))) {
				shapes.begin(pass, ShapeRendererTest.PROJECTION, Matrix4f.IDENTITY);
				for (int draw = 0; draw < 5; draw++) {
					assertTrue(shapes.triangles(ShapeRendererTest.TRIANGLE, new Color(1f, 0f, 0f, 1f), null, true, true));
				}
				shapes.end();
			}
			live[i] = device.liveObjectCount();
			if (i == 0) {
				uploaded = device.uploadedBytes();
			}
		}
		assertEquals(60, device.drawnVertexCount(), "20 draws of 3 vertices");
		for (int i = 1; i < live.length; i++) {
			assertEquals(live[0], live[i], "no buffer, texture or set made in a later frame: the ring serves the vertices");
		}
		assertEquals(uploaded, device.uploadedBytes(), "the vertices are written into the ring, never uploaded");
		shapes.release();
	}

	@Test
	void nothingIsDrawnWithoutAPassOrAProjectionOrVertices() {
		final NullDevice device = new NullDevice();
		final ShapeRenderer shapes = new ShapeRenderer();
		final Logger logger = (Logger) LoggerFactory.getLogger(ShapeRenderer.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		try (Frame frame = device.beginFrame()) {
			try {
				for (int i = 0; i < 4; i++) {
					shapes.begin(null, ShapeRendererTest.PROJECTION, Matrix4f.IDENTITY);
					assertFalse(shapes.lines(ShapeRendererTest.SEGMENT, new Color(1f, 1f, 0f, 1f), null, true, false), "no pass of a view");
				}
			} finally {
				logger.detachAppender(appender);
			}
			try (ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
				shapes.begin(pass, null, Matrix4f.IDENTITY);
				assertFalse(shapes.lines(ShapeRendererTest.SEGMENT, new Color(1f, 1f, 0f, 1f), null, true, false), "no projection");
				shapes.begin(pass, ShapeRendererTest.PROJECTION, Matrix4f.IDENTITY);
				assertFalse(shapes.lines(List.of(), new Color(1f, 1f, 0f, 1f), null, true, false), "no vertex");
				assertFalse(pass.hasBegun(), "nothing was recorded");
			}
			try (ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 0, 0))) {
				shapes.begin(pass, ShapeRendererTest.PROJECTION, Matrix4f.IDENTITY);
				assertFalse(shapes.lines(ShapeRendererTest.SEGMENT, new Color(1f, 1f, 0f, 1f), null, true, false), "a view without pixels");
			}
		}
		assertEquals(0, device.drawCalls());
		final long warnings = appender.list.stream().filter(event -> event.getLevel() == Level.WARN).count();
		assertEquals(1, warnings, "one warning, not one per frame");
		shapes.release();
	}

	@Test
	void aNewDeviceMakesTheObjectsAgainAndReleaseGivesThemBack() {
		final NullDevice first = new NullDevice();
		final ShapeRenderer shapes = new ShapeRenderer();
		try (Frame frame = first.beginFrame(); ViewPass pass = ViewPass.open(first, frame, new PixelRect(0, 0, 64, 64))) {
			shapes.begin(pass, ShapeRendererTest.PROJECTION, Matrix4f.IDENTITY);
			assertTrue(shapes.lines(ShapeRendererTest.SEGMENT, new Color(1f, 1f, 0f, 1f), null, true, false));
		}
		final ShaderProgram program = shapes.program();
		final NullDevice second = new NullDevice();
		try (Frame frame = second.beginFrame(); ViewPass pass = ViewPass.open(second, frame, new PixelRect(0, 0, 64, 64))) {
			shapes.begin(pass, ShapeRendererTest.PROJECTION, Matrix4f.IDENTITY);
			assertTrue(shapes.lines(ShapeRendererTest.SEGMENT, new Color(1f, 1f, 0f, 1f), null, true, false));
		}
		assertNotSame(program, shapes.program(), "made again on the other device");
		assertEquals(1, second.drawCalls());
		shapes.release();
		assertNull(shapes.program());
		assertEquals(0, shapes.pipelineCount());
	}

	@Test
	void aProgramThatDoesNotLoadIsNotDrawnWithOneWarning() {
		final NullDevice device = new NullDevice();
		device.registerProgram(new Uri("DATA", "shapeNative.vert", "ege"), new Uri("DATA", "shapeNative.frag", "ege"), ProgramReflection.EMPTY);
		final ShapeRenderer shapes = new ShapeRenderer();
		final Logger logger = (Logger) LoggerFactory.getLogger(ShapeRenderer.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 64, 64))) {
			for (int i = 0; i < 5; i++) {
				shapes.begin(pass, ShapeRendererTest.PROJECTION, Matrix4f.IDENTITY);
				assertFalse(shapes.lines(ShapeRendererTest.SEGMENT, new Color(1f, 1f, 0f, 1f), null, true, false));
			}
			assertFalse(pass.hasBegun(), "nothing was recorded");
		} finally {
			logger.detachAppender(appender);
		}
		assertEquals(0, device.drawCalls());
		final long warnings = appender.list.stream().filter(event -> event.getLevel() == Level.WARN).count();
		assertEquals(1, warnings, "one warning, not one per frame");
	}
}
