package org.atriasoft.ege.lab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.ValueLayout;
import java.util.List;

import org.atriasoft.ege.Ege;
import org.atriasoft.ege.render.ViewPass;
import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.render.BlendFactor;
import org.atriasoft.gale.render.CompareFunc;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.PolygonMode;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.UniformRef;
import org.atriasoft.gale.render.nil.NullDevice;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * The lab renderer on gale's render API, on the null device (lot R4.3g): the native programs of the build (their real
 * reflection), one pass for a view with the draws in the order of the old renderer, the state of each kind of draw, the sun in
 * the Draw block, the buffers of the parts kept and given back, the overlay in the ring, and what is not drawn.
 */
class LabRendererTest {
	private static final ValueLayout.OfFloat FLOAT = ValueLayout.JAVA_FLOAT_UNALIGNED;
	private static final Matrix4f PROJECTION = Matrix4f.createMatrixPerspective(1.0f, 1.5f, 0.1f, 500.0f);
	private static final Matrix4f VIEW = Matrix4f.IDENTITY;
	private static final Vector3f EYE = new Vector3f(1.0f, 2.0f, 3.0f);
	private static final Vector3f A = new Vector3f(0.0f, 0.0f, -5.0f);
	private static final Vector3f B = new Vector3f(1.0f, 0.0f, -5.0f);
	private static final Vector3f C = new Vector3f(0.0f, 1.0f, -5.0f);

	private GaleContext context;

	@BeforeAll
	static void libraries() {
		Gale.init();
		Ege.init();
	}

	/** No window context: the renderer makes its buffers at its first draw, on the device of the pass. */
	@BeforeEach
	void noContext() {
		this.context = GaleContext.getContext();
		GaleContext.setContext(null);
	}

	@AfterEach
	void giveTheContextBack() {
		GaleContext.setContext(this.context);
	}

	/** A content with one triangle of each kind: opaque, translucent, a line, a line on top. */
	private static LabMesh content() {
		final LabMesh mesh = new LabMesh();
		mesh.triangle(new Color(1f, 0f, 0f, 1f), LabRendererTest.A, LabRendererTest.B, LabRendererTest.C);
		mesh.triangle(new Color(0f, 1f, 0f, 0.5f), LabRendererTest.A, LabRendererTest.B, LabRendererTest.C);
		mesh.line(new Color(0f, 0f, 1f, 1f), LabRendererTest.A, LabRendererTest.B);
		mesh.lineOnTop(new Color(1f, 1f, 0f, 1f), LabRendererTest.A, LabRendererTest.C);
		return mesh;
	}

	private static LabMesh figure() {
		final LabMesh mesh = new LabMesh();
		mesh.triangle(new Color(0f, 0f, 1f, 1f), LabRendererTest.A, LabRendererTest.C, LabRendererTest.B);
		return mesh;
	}

	/** Draw one view into one pass; the number of draws recorded. */
	private static long drawView(final NullDevice device, final LabRenderer renderer, final boolean shadowed) {
		final long before = device.drawCalls();
		try (Frame frame = device.beginFrame()) {
			renderer.prepare(device, frame);
			try (ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
				assertTrue(renderer.draw(pass, LabRendererTest.PROJECTION, LabRendererTest.VIEW, LabRendererTest.EYE, shadowed));
				assertEquals(1, pass.passCount(), "one pass for the whole view");
			}
		}
		return device.drawCalls() - before;
	}

	@Test
	void aViewIsOnePassWithTheLayersInTheOrderOfTheOldRenderer() {
		final NullDevice device = new NullDevice();
		final LabRenderer renderer = new LabRenderer(null);
		final LabMesh overlay = new LabMesh();
		overlay.triangle(new Color(1f, 0f, 1f, 1f), LabRendererTest.A, LabRendererTest.B, LabRendererTest.C);
		overlay.triangle(new Color(0f, 1f, 1f, 0.5f), LabRendererTest.A, LabRendererTest.B, LabRendererTest.C);
		overlay.line(new Color(0f, 0f, 1f, 1f), LabRendererTest.A, LabRendererTest.B);
		overlay.lineOnTop(new Color(1f, 1f, 0f, 1f), LabRendererTest.A, LabRendererTest.C);
		renderer.show(List.of(LabRendererTest.content()), overlay, LabRendererTest.figure());
		final long drawn = LabRendererTest.drawView(device, renderer, true);
		// the ground, the opaque content, the human, the opaque overlay, the translucent content, the translucent overlay, the lines
		// of the content, of the overlay, the lines on top of the content, of the overlay
		assertEquals(10, drawn);
		assertEquals(6 + (3 + 3 + 2 + 2) + 3 + (3 + 3 + 2 + 2), device.drawnVertexCount(), "the ground has two triangles, a layer its vertices");
		renderer.release();
	}

	@Test
	void theDrawLogIsTheOrderOfTheKindsAndTheGridFlagIsOnForTheGroundAlone() {
		final NullDevice device = new NullDevice();
		final LabRenderer renderer = new LabRenderer(null);
		final LabMesh overlay = LabRendererTest.content();
		renderer.show(List.of(LabRendererTest.content()), overlay, LabRendererTest.figure());
		// the first draw makes the pipelines: the log of the second one names them
		LabRendererTest.drawView(device, renderer, true);
		final List<PipelineState> states = renderer.pipelineStates();
		final int grid = renderer.litProgram().uniform("in_grid").offset();
		try (RecordingFrame frame = new RecordingFrame(device.beginFrame())) {
			frame.name(states, grid);
			renderer.prepare(device, frame);
			try (ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
				assertTrue(renderer.draw(pass, LabRendererTest.PROJECTION, LabRendererTest.VIEW, LabRendererTest.EYE, true));
			}
			assertEquals(List.of(
					"pass",
					// the lit pipeline: the flag of the ground on for the ground alone, then off for the rest
					"pipeline 0", "push 0", "push 1", "draw 6", "push 0",
					// the opaque content, the human, the opaque overlay
					"draw 3", "draw 3", "draw 3",
					// the translucent pipeline, the flag off: the content, then the overlay
					"pipeline 1", "push 0", "draw 3", "draw 3",
					// the lines (tested): the content, then the overlay
					"pipeline 2", "draw 2", "draw 2",
					// the lines on top: the content, then the overlay
					"pipeline 3", "draw 2", "draw 2",
					"end"), frame.drain());
		}
		// the ground left out from below: no push of the flag at 1, the opaque layers still follow the lit pipeline
		renderer.setGroundHiddenBelow(true);
		try (RecordingFrame frame = new RecordingFrame(device.beginFrame())) {
			frame.name(states, grid);
			renderer.prepare(device, frame);
			try (ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
				assertTrue(renderer.draw(pass, LabRendererTest.PROJECTION, LabRendererTest.VIEW, new Vector3f(0.0f, -1.0f, 0.0f), true));
			}
			final List<String> log = frame.drain();
			assertFalse(log.contains("push 1"), "the ground is not drawn, its flag is never sent");
			assertEquals(List.of("pass", "pipeline 0", "push 0", "draw 3", "draw 3", "draw 3"), log.subList(0, 6));
		}
		renderer.release();
	}

	@Test
	void theStateOfEachKindOfDrawIsTheOneTheFacadeGaveIt() {
		final NullDevice device = new NullDevice();
		final LabRenderer renderer = new LabRenderer(null);
		renderer.show(List.of(LabRendererTest.content()), null, null);
		LabRendererTest.drawView(device, renderer, true);
		final List<PipelineState> states = renderer.pipelineStates();
		assertEquals(4, states.size());
		final PipelineState lit = states.get(0);
		assertEquals(Topology.TRIANGLES, lit.topology());
		assertEquals(CullMode.NONE, lit.raster().cull());
		assertEquals(PolygonMode.FILL, lit.raster().polygonMode());
		assertTrue(lit.depth().test());
		assertTrue(lit.depth().write());
		assertEquals(CompareFunc.LESS, lit.depth().func());
		assertFalse(lit.blend().enabled(), "the facade drew the lit triangles with the blending off");
		final PipelineState translucent = states.get(1);
		assertEquals(Topology.TRIANGLES, translucent.topology());
		assertTrue(translucent.depth().test(), "the translucent triangles are tested");
		assertFalse(translucent.depth().write(), "and never written");
		assertTrue(translucent.blend().enabled());
		assertEquals(BlendFactor.SRC_ALPHA, translucent.blend().srcColor());
		assertEquals(BlendFactor.ONE_MINUS_SRC_ALPHA, translucent.blend().dstColor());
		final PipelineState lines = states.get(2);
		assertEquals(Topology.LINES, lines.topology());
		assertTrue(lines.depth().test());
		assertTrue(lines.depth().write(), "the depth mask was back on for the lines");
		assertTrue(lines.blend().enabled(), "the blending the translucent step left on");
		final PipelineState onTop = states.get(3);
		assertEquals(Topology.LINES, onTop.topology());
		assertFalse(onTop.depth().test(), "over everything");
		assertFalse(onTop.depth().write());
		assertTrue(onTop.blend().enabled());
		renderer.release();
	}

	@Test
	void theSunAndTheEyeAreTheDrawBlockAndNoShadowIsNoCaster() {
		final NullDevice device = new NullDevice();
		final LabRenderer renderer = new LabRenderer(null);
		renderer.show(List.of(LabRendererTest.content()), null, null);
		LabRendererTest.drawView(device, renderer, true);
		final UniformRef toSun = renderer.litProgram().uniform("in_toSun");
		final UniformRef eye = renderer.litProgram().uniform("in_eye");
		final UniformRef strength = renderer.litProgram().uniform("in_shadowStrength");
		assertFalse(toSun.isAbsent());
		assertEquals(LabRenderer.TO_SUN.x(), renderer.sunData().data().get(LabRendererTest.FLOAT, toSun.offset()));
		assertEquals(LabRenderer.TO_SUN.y(), renderer.sunData().data().get(LabRendererTest.FLOAT, toSun.offset() + 4L));
		assertEquals(LabRenderer.TO_SUN.z(), renderer.sunData().data().get(LabRendererTest.FLOAT, toSun.offset() + 8L));
		assertEquals(LabRendererTest.EYE.y(), renderer.sunData().data().get(LabRendererTest.FLOAT, eye.offset() + 4L));
		assertEquals(LabRenderer.SHADOW_STRENGTH, renderer.sunData().data().get(LabRendererTest.FLOAT, strength.offset()));
		assertEquals(0, renderer.lastShadows().casterCount(), "no shadow engine: the receivers see everything lit");
		// the views with and without the shadows of a real engine: LabRendererShadowTest
		renderer.release();
	}

	@Test
	void thePartsKeepTheirBuffersAndTheOnesThatGoAreGivenBack() {
		final NullDevice device = new NullDevice();
		final LabRenderer renderer = new LabRenderer(null);
		final LabMesh first = LabRendererTest.content();
		final LabMesh second = LabRendererTest.content();
		renderer.show(List.of(first, second), null, null);
		LabRendererTest.drawView(device, renderer, true);
		final int withTwo = device.liveObjectCount();
		LabRendererTest.drawView(device, renderer, true);
		assertEquals(withTwo, device.liveObjectCount(), "a second frame makes nothing");
		// the same parts again: nothing is made
		renderer.show(List.of(first, second), null, null);
		LabRendererTest.drawView(device, renderer, true);
		assertEquals(withTwo, device.liveObjectCount());
		// one part goes: its four buffers (a part made of one triangle of each kind) go to destroyLater
		final long destroyed = device.destroyedObjectCount() + device.pendingDestroyCount();
		renderer.show(List.of(first), null, null);
		assertEquals(destroyed + 4, device.destroyedObjectCount() + device.pendingDestroyCount(), "the buffers of the part that went");
		LabRendererTest.drawView(device, renderer, true);
		renderer.release();
	}

	@Test
	void theOverlayIsWrittenIntoTheRingAndMakesNoBuffer() {
		final NullDevice device = new NullDevice();
		final LabRenderer renderer = new LabRenderer(null);
		renderer.show(List.of(), LabRendererTest.content(), null);
		final long drawn = LabRendererTest.drawView(device, renderer, true);
		assertEquals(5, drawn, "the ground and the four layers of the overlay");
		// the ring is made by the first draw that uses it: another overlay, several frames, no object more
		final int live = device.liveObjectCount();
		renderer.show(List.of(), LabRendererTest.content(), null);
		for (int i = 0; i < 3; i++) {
			assertEquals(5, LabRendererTest.drawView(device, renderer, true));
		}
		assertEquals(live, device.liveObjectCount(), "the overlay makes no buffer: it goes into the ring of the frame, again at each draw");
		renderer.release();
	}

	@Test
	void theGroundIsLeftOutFromBelowWhenAsked() {
		final NullDevice device = new NullDevice();
		final LabRenderer renderer = new LabRenderer(null);
		renderer.show(List.of(LabRendererTest.content()), null, null);
		renderer.setGroundHiddenBelow(true);
		final long withGround = LabRendererTest.drawView(device, renderer, true);
		// the eye of drawView is above the ground: still drawn
		assertEquals(5, withGround, "the ground, then the four layers of the content");
		final long before = device.drawCalls();
		try (Frame frame = device.beginFrame()) {
			renderer.prepare(device, frame);
			try (ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
				assertTrue(renderer.draw(pass, LabRendererTest.PROJECTION, LabRendererTest.VIEW, new Vector3f(0.0f, -1.0f, 0.0f), true));
			}
		}
		assertEquals(4, device.drawCalls() - before, "the eye under the ground: the ground is not drawn");
		renderer.release();
	}

	@Test
	void aNewDeviceMakesEverythingAgainAndReleaseGivesItBack() {
		final NullDevice first = new NullDevice();
		final LabRenderer renderer = new LabRenderer(null);
		renderer.show(List.of(LabRendererTest.content()), null, LabRendererTest.figure());
		LabRendererTest.drawView(first, renderer, true);
		final ShaderProgram program = renderer.litProgram();
		final NullDevice second = new NullDevice();
		assertEquals(6, LabRendererTest.drawView(second, renderer, true), "the ground, the four layers and the human, on the other device");
		assertNotSame(program, renderer.litProgram(), "the programs are made again on the other device");
		assertTrue(first.isReleased(program) || first.pendingDestroyCount() > 0, "the old program goes to destroyLater");
		renderer.release();
		assertNull(renderer.litProgram());
		assertTrue(second.pendingDestroyCount() > 0, "release() gives the buffers and the programs back");
		// and it draws nothing any more
		try (Frame frame = second.beginFrame(); ViewPass pass = ViewPass.open(second, frame, new PixelRect(0, 0, 64, 64))) {
			assertFalse(renderer.draw(pass, LabRendererTest.PROJECTION, LabRendererTest.VIEW, LabRendererTest.EYE, true));
		}
	}

	@Test
	void nothingIsDrawnOutsideAViewWithPixelsOrWithoutItsDummyMapAndItIsToldOnce() {
		final NullDevice device = new NullDevice();
		final LabRenderer renderer = new LabRenderer(null);
		renderer.show(List.of(LabRendererTest.content()), null, null);
		final Logger logger = (Logger) LoggerFactory.getLogger(LabRenderer.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		try (Frame frame = device.beginFrame()) {
			for (int i = 0; i < 3; i++) {
				try (ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 0, 0))) {
					assertFalse(renderer.draw(pass, LabRendererTest.PROJECTION, LabRendererTest.VIEW, LabRendererTest.EYE, true), "no pixel");
				}
			}
			// a pass with pixels, but the dummy shadow map of the set 0 was never made (prepare was not called)
			try (ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 64, 64))) {
				assertFalse(renderer.draw(pass, LabRendererTest.PROJECTION, LabRendererTest.VIEW, LabRendererTest.EYE, true));
				assertFalse(pass.hasBegun(), "nothing was recorded");
			}
		} finally {
			logger.detachAppender(appender);
		}
		assertEquals(0, device.drawCalls());
		final long warnings = appender.list.stream().filter(event -> event.getLevel() == Level.WARN).count();
		assertEquals(1, warnings, "one warning for the view without pixels, not one per frame");
		renderer.release();
	}

	@Test
	void aProgramThatDoesNotLoadDrawsNo3DWithOneErrorAndNoFallback() {
		final NullDevice device = new NullDevice();
		device.registerProgram(new Uri("DATA", "lab/labLitNative.vert", "ege"), new Uri("DATA", "lab/labLitNative.frag", "ege"),
				ProgramReflection.EMPTY);
		final LabRenderer renderer = new LabRenderer(null);
		renderer.show(List.of(LabRendererTest.content()), null, null);
		final Logger logger = (Logger) LoggerFactory.getLogger(LabRenderer.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		try (Frame frame = device.beginFrame()) {
			renderer.prepare(device, frame);
			try (ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 64, 64))) {
				for (int i = 0; i < 4; i++) {
					assertFalse(renderer.draw(pass, LabRendererTest.PROJECTION, LabRendererTest.VIEW, LabRendererTest.EYE, true));
				}
				assertFalse(pass.hasBegun(), "nothing was recorded");
			}
		} finally {
			logger.detachAppender(appender);
		}
		assertEquals(0, device.drawCalls());
		final long errors = appender.list.stream().filter(event -> event.getLevel() == Level.ERROR).count();
		assertEquals(1, errors, "one error, not one per draw");
		renderer.release();
	}
}
