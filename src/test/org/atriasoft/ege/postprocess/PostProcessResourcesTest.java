package org.atriasoft.ege.postprocess;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;

import org.atriasoft.ege.Ege;
import org.atriasoft.ege.render.ClipSpace;
import org.atriasoft.ege.render.TargetPool;
import org.atriasoft.ege.render.TargetSize;
import org.atriasoft.ege.render.TargetSpec;
import org.atriasoft.ege.render.ViewPass;
import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.CommandEncoder;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.IndexType;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderTarget;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.UniformRef;
import org.atriasoft.gale.render.VertexLayout;
import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.loader3d.resources.MeshDraw;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * The post-process on gale's render API on the null device (lot R4.3e): the silhouette is a pass of its own on the target of the
 * entity (cleared, one draw of the mesh, its own depth), the effects are draws of a full-screen quad into the pass of the view with
 * the state of the effect, nothing is left to restore, the set that samples a silhouette is made once, and what is not drawn.
 */
class PostProcessResourcesTest {
	private static final ValueLayout.OfFloat FLOAT = ValueLayout.JAVA_FLOAT_UNALIGNED;
	private static final int VERTICES = 6;
	private static final TargetSpec SPEC = new TargetSpec("silhouette.test", TextureFormat.R8, TargetSize.ofView(), 1, StoreOp.DONT_CARE);

	@BeforeAll
	static void libraries() {
		Gale.init();
		Ege.init();
	}

	/** A mesh of the layout every mesh of loader3d has: the positions in the stream 0, then the other streams. */
	private static MeshDraw mesh(final NullDevice device, final boolean indexed, final Topology topology) {
		final List<GpuBuffer> streams = new ArrayList<>(Arrays.asList(new GpuBuffer[4]));
		streams.set(0, device.createBuffer(new BufferDesc("positions", VERTICES * 12L, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC),
				MemorySegment.ofArray(new float[VERTICES * 3])));
		GpuBuffer indices = null;
		if (indexed) {
			indices = device.createBuffer(new BufferDesc("indices", VERTICES * 4L, EnumSet.of(BufferUsage.INDEX), BufferUpdate.STATIC),
					MemorySegment.ofArray(new int[] { 0, 1, 2, 3, 4, 5 }));
		}
		return new MeshDraw(VertexLayout.SEPARATE_STREAMS, streams, indices, IndexType.UINT32, VERTICES, topology, null);
	}

	private static RenderTarget target(final NullDevice device, final TargetPool pool, final Frame frame, final int width, final int height) {
		pool.ensure(device, frame.index(), PostProcessResourcesTest.SPEC, "main", width, height);
		return pool.target(PostProcessResourcesTest.SPEC.name(), "main");
	}

	private static float value(final UniformData data, final UniformRef ref, final int component) {
		assertFalse(ref.isAbsent());
		return data.data().get(PostProcessResourcesTest.FLOAT, ref.offset() + 4L * component);
	}

	/** A frame whose encoder notes the description of the passes it begins. */
	private static Frame recording(final Frame frame, final List<RenderPassDesc> passes) {
		final ClassLoader loader = Frame.class.getClassLoader();
		return (Frame) Proxy.newProxyInstance(loader, new Class<?>[] { Frame.class }, (proxy, method, args) -> {
			try {
				final Object result = method.invoke(frame, args);
				if (method.getName().equals("encoder") && result instanceof final CommandEncoder encoder) {
					return Proxy.newProxyInstance(loader, new Class<?>[] { CommandEncoder.class }, (encoderProxy, encoderMethod, encoderArgs) -> {
						if (encoderMethod.getName().equals("beginPass")) {
							passes.add((RenderPassDesc) encoderArgs[0]);
						}
						try {
							return encoderMethod.invoke(encoder, encoderArgs);
						} catch (final InvocationTargetException e) {
							throw e.getCause();
						}
					});
				}
				return result;
			} catch (final InvocationTargetException e) {
				throw e.getCause();
			}
		});
	}

	@Test
	void theSilhouetteIsAPassOfItsOwnOnTheTargetOfTheEntity() {
		final NullDevice device = new NullDevice();
		final PostProcessResources resources = new PostProcessResources();
		final TargetPool pool = new TargetPool();
		final MeshDraw mesh = PostProcessResourcesTest.mesh(device, true, Topology.TRIANGLES);
		final Matrix4f projection = Matrix4f.createMatrixPerspective(1.2f, 1.5f, 0.5f, 400f);
		final Matrix4f transform = Matrix4f.createMatrixScale(7, 8, 9);
		final List<RenderPassDesc> passes = new ArrayList<>();
		try (Frame real = device.beginFrame()) {
			final Frame frame = PostProcessResourcesTest.recording(real, passes);
			final RenderTarget target = PostProcessResourcesTest.target(device, pool, frame, 64, 48);
			assertNotNull(target);
			assertTrue(resources.silhouette(frame, device, target, projection, Matrix4f.createMatrixScale(1, 1, 1), transform, mesh));
			assertEquals(1, device.passCount());
			assertEquals(1, device.drawCalls(), "one draw of the mesh");
			assertEquals(VERTICES, device.drawnVertexCount());
			assertEquals(1, passes.size());
			final RenderPassDesc pass = passes.get(0);
			assertEquals("ege.silhouette", pass.label());
			assertEquals(1, pass.colors().size());
			assertEquals(LoadOp.CLEAR, pass.colors().get(0).load(), "an effect never samples what an earlier frame left");
			assertEquals(StoreOp.STORE, pass.colors().get(0).store(), "the effects read it");
			assertEquals(0.0f, pass.colors().get(0).clearColor().r());
			assertEquals(0.0f, pass.colors().get(0).clearColor().a());
			assertSame(target.color(0), pass.colors().get(0).view().texture());
			assertEquals(LoadOp.CLEAR, pass.depth().load());
			assertEquals(StoreOp.DONT_CARE, pass.depth().store(), "its own depth is not kept");
			assertEquals(1.0f, pass.depth().clearDepth());
			assertSame(target.depth(), pass.depth().view().texture());
		}
		final PipelineState state = resources.silhouettePipelineOf(VertexLayout.SEPARATE_STREAMS, Topology.TRIANGLES).state();
		assertEquals(Topology.TRIANGLES, state.topology());
		assertEquals(DepthState.LESS_WRITE, state.depth(), "its own depth: a mesh hides itself");
		assertEquals(BlendState.OPAQUE, state.blend());
		assertEquals(CullMode.NONE, state.raster().cull(), "no culling, as the facade drew it");
		assertEquals(1, state.vertexLayout().attributes().size(), "the position alone");
		assertSame(resources.silhouetteProgram(), state.program());
		// the blocks at the offsets of the reflection: the projection with its depth in [0, 1], the transformation pushed
		final UniformData draw = resources.silhouetteDraw();
		final UniformRef projectionRef = resources.silhouetteProgram().uniform("in_matrixProjection");
		final float[] converted = ClipSpace.zeroToOne(projection).asArrayTransposed();
		final MemorySegment data = draw.data();
		for (int i = 0; i < 16; i++) {
			assertEquals(converted[i], data.get(PostProcessResourcesTest.FLOAT, projectionRef.offset() + 4L * i), 1e-6f, "element " + i);
		}
		final UniformRef transformRef = resources.silhouetteProgram().uniform("in_matrixTransformation");
		assertEquals(UniformRef.PUSH_CONSTANTS, transformRef.set());
		assertEquals(7.0f, PostProcessResourcesTest.value(resources.silhouettePush(), transformRef, 0));
		assertEquals(8.0f, PostProcessResourcesTest.value(resources.silhouettePush(), transformRef, 5));
		assertEquals(9.0f, PostProcessResourcesTest.value(resources.silhouettePush(), transformRef, 10));
		resources.release();
	}

	@Test
	void aMeshThatIsNotSentYetStillClearsTheTargetAndAnUnindexedOneIsDrawnByVertices() {
		final NullDevice device = new NullDevice();
		final PostProcessResources resources = new PostProcessResources();
		final TargetPool pool = new TargetPool();
		final Matrix4f projection = Matrix4f.createMatrixPerspective(1.2f, 1.5f, 0.5f, 400f);
		final Matrix4f identity = Matrix4f.createMatrixScale(1, 1, 1);
		try (Frame frame = device.beginFrame()) {
			final RenderTarget target = PostProcessResourcesTest.target(device, pool, frame, 32, 32);
			assertTrue(resources.silhouette(frame, device, target, projection, identity, identity, null), "the pass is recorded");
			assertEquals(1, device.passCount(), "cleared, so an effect never samples an old frame");
			assertEquals(0, device.drawCalls());
			assertTrue(resources.silhouette(frame, device, target, projection, identity, identity,
					PostProcessResourcesTest.mesh(device, false, Topology.TRIANGLES)));
			assertEquals(1, device.drawCalls());
			assertEquals(VERTICES, device.drawnVertexCount());
			// another topology is another pipeline, the same one for the entities that share it
			assertTrue(resources.silhouette(frame, device, target, projection, identity, identity,
					PostProcessResourcesTest.mesh(device, true, Topology.LINES)));
			assertTrue(resources.silhouette(frame, device, target, projection, identity, identity,
					PostProcessResourcesTest.mesh(device, true, Topology.LINES)));
			assertEquals(2, resources.pipelineCount());
			assertNotNull(resources.silhouettePipelineOf(VertexLayout.SEPARATE_STREAMS, Topology.LINES));
			assertNull(resources.silhouettePipelineOf(VertexLayout.SEPARATE_STREAMS, Topology.POINTS));
			assertFalse(resources.silhouette(frame, device, null, projection, identity, identity, null), "no target, no pass");
		}
		resources.release();
	}

	@Test
	void theEffectsDrawAQuadIntoThePassOfTheViewWithTheStateOfTheEffect() {
		final NullDevice device = new NullDevice();
		final PostProcessResources resources = new PostProcessResources();
		final TargetPool pool = new TargetPool();
		try (Frame frame = device.beginFrame()) {
			final RenderTarget target = PostProcessResourcesTest.target(device, pool, frame, 100, 50);
			assertTrue(resources.silhouette(frame, device, target, Matrix4f.createMatrixPerspective(1.2f, 1.5f, 0.5f, 400f),
					Matrix4f.createMatrixScale(1, 1, 1), Matrix4f.createMatrixScale(1, 1, 1), null));
			final long passes = device.passCount();
			try (ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 100, 50))) {
				final PostProcessMask mask = new PostProcessMask(view, target.color(0), pool.generation(PostProcessResourcesTest.SPEC.name(), "main"),
						target.width(), target.height());
				new OutlineEffect(6.0f, new Color(0.1f, 0.2f, 0.3f, 0.4f)).render(resources, mask);
				new TintOverlayEffect(new Color(1, 0, 0, 0.5f)).render(resources, mask);
				new AdditiveOverlayEffect(new Color(1, 1, 1, 0.25f)).render(resources, mask);
				assertEquals(1, view.passCount(), "the pass of the view is never interrupted");
			}
			assertEquals(passes + 1, device.passCount(), "the three effects share the one pass of the view");
		}
		assertEquals(3, device.drawCalls());
		assertEquals(18, device.drawnVertexCount(), "two triangles per effect");
		assertEquals(3, resources.pipelineCount());
		final PipelineState outline = resources.effectPipelineOf(true, false).state();
		final PipelineState tint = resources.effectPipelineOf(false, false).state();
		final PipelineState glow = resources.effectPipelineOf(false, true).state();
		for (final PipelineState state : List.of(outline, tint, glow)) {
			assertEquals(Topology.TRIANGLES, state.topology());
			assertEquals(DepthState.OFF, state.depth(), "no depth test, no write: nothing to restore for the draws that follow");
			assertEquals(CullMode.NONE, state.raster().cull());
			assertEquals(2, state.vertexLayout().attributes().size(), "a position and a texture coordinate");
		}
		assertEquals(BlendState.ALPHA, outline.blend());
		assertEquals(BlendState.ALPHA, tint.blend());
		assertEquals(BlendState.ADDITIVE, glow.blend(), "SRC_ALPHA, ONE");
		assertNotSame(outline.program(), tint.program());
		assertSame(tint.program(), glow.program(), "the tint and the glow share the mask program");
		resources.release();
	}

	@Test
	void theValuesOfAnEffectAreInItsDrawBlock() {
		final NullDevice device = new NullDevice();
		final PostProcessResources resources = new PostProcessResources();
		final TargetPool pool = new TargetPool();
		try (Frame frame = device.beginFrame()) {
			final RenderTarget target = PostProcessResourcesTest.target(device, pool, frame, 200, 100);
			try (ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 200, 100))) {
				final PostProcessMask mask = new PostProcessMask(view, target.color(0), 1L, 200, 100);
				assertTrue(resources.outline(mask, new Color(0.1f, 0.2f, 0.3f, 0.4f), 5.0f));
				final PipelineState state = resources.effectPipelineOf(true, false).state();
				final UniformData draw = resources.effectDraw(true);
				final UniformRef color = state.program().uniform("in_outlineColor");
				assertEquals(0.1f, PostProcessResourcesTest.value(draw, color, 0));
				assertEquals(0.2f, PostProcessResourcesTest.value(draw, color, 1));
				assertEquals(0.3f, PostProcessResourcesTest.value(draw, color, 2));
				assertEquals(0.4f, PostProcessResourcesTest.value(draw, color, 3));
				assertEquals(5.0f, PostProcessResourcesTest.value(draw, state.program().uniform("in_outlineSize"), 0));
				final UniformRef texel = state.program().uniform("in_texelSize");
				assertEquals(1.0f / 200, PostProcessResourcesTest.value(draw, texel, 0), 1e-9f);
				assertEquals(1.0f / 100, PostProcessResourcesTest.value(draw, texel, 1), 1e-9f);
				assertTrue(resources.overlay(mask, new Color(1, 0.5f, 0.25f, 0.75f), true));
				final UniformRef overlay = resources.effectPipelineOf(false, true).state().program().uniform("in_overlayColor");
				assertEquals(0.5f, PostProcessResourcesTest.value(resources.effectDraw(false), overlay, 1));
				assertEquals(0.75f, PostProcessResourcesTest.value(resources.effectDraw(false), overlay, 3));
			}
		}
		resources.release();
	}

	@Test
	void theSetOfASilhouetteIsMadeOnceAndAgainWhenTheTargetIsMadeAgain() {
		final NullDevice device = new NullDevice();
		final PostProcessResources resources = new PostProcessResources();
		final TargetPool pool = new TargetPool();
		try (Frame frame = device.beginFrame()) {
			RenderTarget target = PostProcessResourcesTest.target(device, pool, frame, 100, 50);
			try (ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 100, 50))) {
				PostProcessMask mask = new PostProcessMask(view, target.color(0), pool.generation(PostProcessResourcesTest.SPEC.name(), "main"), 100, 50);
				for (int i = 0; i < 3; i++) {
					assertTrue(resources.overlay(mask, Color.WHITE, false));
					assertTrue(resources.overlay(mask, Color.WHITE, true));
				}
				assertEquals(1, resources.setBuilds(), "the same silhouette: the same set, for the tint and the glow (one program)");
				assertTrue(resources.outline(mask, Color.WHITE, 3.0f));
				assertEquals(2, resources.setBuilds(), "the outline has a program, so a set, of its own");
				// the view is resized: the target is made again, its generation moves, the set is made again
				final long generation = pool.generation(PostProcessResourcesTest.SPEC.name(), "main");
				target = PostProcessResourcesTest.target(device, pool, frame, 200, 80);
				assertTrue(pool.generation(PostProcessResourcesTest.SPEC.name(), "main") != generation, "a new generation");
				mask = new PostProcessMask(view, target.color(0), pool.generation(PostProcessResourcesTest.SPEC.name(), "main"), 200, 80);
				assertTrue(resources.overlay(mask, Color.WHITE, false));
				assertEquals(3, resources.setBuilds());
			}
		}
		resources.release();
	}

	@Test
	void anEffectWithoutAViewOrAMaskDrawsNothing() {
		final NullDevice device = new NullDevice();
		final PostProcessResources resources = new PostProcessResources();
		try (Frame frame = device.beginFrame(); ViewPass empty = ViewPass.open(device, frame, new PixelRect(0, 0, 0, 0))) {
			assertFalse(resources.overlay(new PostProcessMask(empty, null, 0L, 0, 0), Color.WHITE, false));
			assertFalse(resources.outline(new PostProcessMask(null, null, 0L, 10, 10), Color.WHITE, 3.0f));
		}
		assertEquals(0, device.drawCalls());
		resources.release();
	}

	@Test
	void aProgramThatDoesNotLoadIsNotDrawnWithOneWarning() {
		final NullDevice device = new NullDevice();
		final Uri quad = new Uri("DATA", "postprocess/fullscreenQuadNative.vert", "ege");
		device.registerProgram(quad, new Uri("DATA", "postprocess/maskOverlayNative.frag", "ege"), ProgramReflection.EMPTY);
		device.registerProgram(new Uri("DATA", "postprocess/silhouetteNative.vert", "ege"), new Uri("DATA", "postprocess/silhouetteNative.frag", "ege"),
				ProgramReflection.EMPTY);
		final PostProcessResources resources = new PostProcessResources();
		final TargetPool pool = new TargetPool();
		final Logger logger = (Logger) LoggerFactory.getLogger(PostProcessResources.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		final Matrix4f identity = Matrix4f.createMatrixScale(1, 1, 1);
		try (Frame frame = device.beginFrame()) {
			final RenderTarget target = PostProcessResourcesTest.target(device, pool, frame, 64, 64);
			try (ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 64, 64))) {
				final PostProcessMask mask = new PostProcessMask(view, target.color(0), 1L, 64, 64);
				for (int i = 0; i < 5; i++) {
					assertFalse(resources.silhouette(frame, device, target, identity, identity, identity, null));
					assertFalse(resources.overlay(mask, Color.WHITE, i % 2 == 0));
				}
				assertFalse(view.hasBegun(), "nothing was recorded");
			}
		} finally {
			logger.detachAppender(appender);
		}
		assertEquals(0, device.drawCalls());
		assertEquals(0, device.passCount(), "no silhouette pass either");
		final long warnings = appender.list.stream().filter(event -> event.getLevel() == Level.WARN).count();
		assertEquals(2, warnings, "one warning for the silhouettes and one for the mask effects, not one per frame");
		resources.release();
	}

	@Test
	void aNewDeviceMakesTheObjectsAgainAndReleaseGivesThemBack() {
		final NullDevice first = new NullDevice();
		final PostProcessResources resources = new PostProcessResources();
		final TargetPool pool = new TargetPool();
		final Matrix4f identity = Matrix4f.createMatrixScale(1, 1, 1);
		try (Frame frame = first.beginFrame()) {
			final RenderTarget target = PostProcessResourcesTest.target(first, pool, frame, 64, 64);
			assertTrue(resources.silhouette(frame, first, target, identity, identity, identity, PostProcessResourcesTest.mesh(first, true, Topology.TRIANGLES)));
			try (ViewPass view = ViewPass.open(first, frame, new PixelRect(0, 0, 64, 64))) {
				assertTrue(resources.overlay(new PostProcessMask(view, target.color(0), 1L, 64, 64), Color.WHITE, false));
			}
		}
		final ShaderProgram program = resources.silhouetteProgram();
		final NullDevice second = new NullDevice();
		final TargetPool secondPool = new TargetPool();
		try (Frame frame = second.beginFrame()) {
			final RenderTarget target = PostProcessResourcesTest.target(second, secondPool, frame, 64, 64);
			assertTrue(resources.silhouette(frame, second, target, identity, identity, identity, null));
		}
		assertNotSame(program, resources.silhouetteProgram(), "made again on the other device");
		assertEquals(0, resources.pipelineCount(), "the pipelines of the first device are forgotten");
		final int live = second.liveObjectCount();
		resources.release();
		assertNull(resources.silhouetteProgram());
		for (int i = 0; i < 4; i++) {
			second.beginFrame().close();
		}
		assertTrue(second.liveObjectCount() < live, "the objects are given back");
		assertEquals(0, resources.setBuilds());
	}
}
