package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;

import org.atriasoft.ege.Light;
import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.backend3d.OpenGL.RenderMode;
import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.DepthBias;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.DeviceCapabilities;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.PolygonMode;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.UniformRef;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.VertexInput;
import org.atriasoft.gale.render.nil.NullDevice;
import org.junit.jupiter.api.Test;

/**
 * The wireframe of the map editors through the render API, on the null device: a pipeline in {@link PolygonMode#LINE}
 * (with the overlay's depth bias toward the eye), the streams the legacy program reads, the Draw block; on a device
 * without the {@code wireframe} capability the overlay is not drawn and lines alone are drawn filled.
 */
class WireframeRendererTest {
	private static final Uri VERTEX = new Uri("DATA", "wireframeTest.vert");
	private static final Uri FRAGMENT = new Uri("DATA", "wireframeTest.frag");
	/** Two triangles. */
	private static final int VERTICES = 6;

	/** What the OpenGL device reads from the legacy program: position and colour, the loose uniforms in the Draw block. */
	private static ProgramReflection legacyProgram() {
		final BlockLayout light = BlockLayout.builder("Light").add("color", UniformType.VEC3).add("position", UniformType.VEC3)
				.add("attenuation", UniformType.VEC3).buildStruct();
		final BlockLayout draw = BlockLayout.builder("DrawUniforms").add("in_matrixTransformation", UniformType.MAT4)
				.add("in_matrixProjection", UniformType.MAT4).add("in_matrixView", UniformType.MAT4).addStruct("in_lights", light, 8).build();
		return new ProgramReflection(ShaderDialect.LEGACY,
				List.of(new VertexInput("in_position", 0, UniformType.VEC3), new VertexInput("in_color", 3, UniformType.VEC4)),
				List.of(new SetLayout(2, List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, draw, 16)))), null);
	}

	private static NullDevice device(final boolean wireframe) {
		final DeviceCapabilities d = NullDevice.defaultCapabilities();
		final NullDevice device = new NullDevice(new DeviceCapabilities(d.backend(), d.apiVersion(), d.deviceName(), d.framesInFlight(),
				d.maxTextureSize(), d.maxSamples(), d.maxPushConstantBytes(), d.maxUniformBlockBytes(), d.uniformOffsetAlignment(),
				d.maxSamplersPerStage(), wireframe, d.wideLines(), d.depthBiasClamp(), d.maxAnisotropy(), d.colorTargetFormats(),
				d.depthFormats(), d.depthResolves()));
		device.registerProgram(WireframeRendererTest.VERTEX, WireframeRendererTest.FRAGMENT, WireframeRendererTest.legacyProgram());
		return device;
	}

	/** The streams of a mesh of {@code vertices} vertices: positions and colours, or positions alone. */
	private static GpuBuffer[] streams(final NullDevice device, final int vertices, final boolean colours) {
		final GpuBuffer[] streams = new GpuBuffer[4];
		streams[0] = device.createBuffer(new BufferDesc("positions", vertices * 12L, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC),
				MemorySegment.ofArray(new float[vertices * 3]));
		if (colours) {
			streams[3] = device.createBuffer(new BufferDesc("colours", vertices * 16L, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC),
					MemorySegment.ofArray(new float[vertices * 4]));
		}
		return streams;
	}

	private static void draw(final WireframeRenderer renderer, final ViewPass view, final GpuBuffer[] streams, final int count,
			final RenderMode mode) {
		final Light sun = new Light(Color.WHITE, new Vector3f(0, 100, 0), new Vector3f(1, 0, 0));
		renderer.draw(view, streams, count, mode, Matrix4f.createMatrixPerspective(1f, 1.5f, 0.5f, 800f), Matrix4f.IDENTITY,
				Matrix4f.IDENTITY, new Light[] { sun, null });
	}

	@Test
	void theOverlayIsALinePipelinePulledTowardTheEye() {
		final NullDevice device = WireframeRendererTest.device(true);
		final WireframeRenderer overlay = new WireframeRenderer(WireframeRendererTest.VERTEX, WireframeRendererTest.FRAGMENT, true);
		try (Frame frame = device.beginFrame()) {
			try (ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
				final GpuBuffer[] streams = WireframeRendererTest.streams(device, WireframeRendererTest.VERTICES, true);
				WireframeRendererTest.draw(overlay, view, streams, WireframeRendererTest.VERTICES, RenderMode.TRIANGLE);
				WireframeRendererTest.draw(overlay, view, streams, WireframeRendererTest.VERTICES, RenderMode.TRIANGLE);
				assertEquals(1, view.passCount(), "every mesh in the pass of the view");
			}
		}
		assertEquals(2, device.drawCalls());
		assertEquals(2L * WireframeRendererTest.VERTICES, device.drawnVertexCount());
		final PipelineState state = overlay.lastPipeline().state();
		assertEquals(PolygonMode.LINE, state.raster().polygonMode());
		assertEquals(new DepthBias(-1f, -1f, 0f), state.raster().depthBias(), "the facade's polygonOffset(-1, -1)");
		assertEquals(1f, state.raster().lineWidth());
		assertEquals(Topology.TRIANGLES, state.topology());
		assertEquals(DepthState.LESS_WRITE, state.depth());
		assertEquals(BlendState.ALPHA, state.blend());
		assertEquals(2, state.vertexLayout().attributes().size(), "the position and the colour the program reads");
		assertEquals(1, device.pipelineCount(), "one pipeline for every mesh");
		overlay.release();
	}

	@Test
	void linesAloneHaveNoDepthBias() {
		final NullDevice device = WireframeRendererTest.device(true);
		final WireframeRenderer lines = new WireframeRenderer(WireframeRendererTest.VERTEX, WireframeRendererTest.FRAGMENT, false);
		try (Frame frame = device.beginFrame(); ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			WireframeRendererTest.draw(lines, view, WireframeRendererTest.streams(device, WireframeRendererTest.VERTICES, true),
					WireframeRendererTest.VERTICES, RenderMode.TRIANGLE);
		}
		assertEquals(1, device.drawCalls());
		assertEquals(PolygonMode.LINE, lines.lastPipeline().state().raster().polygonMode());
		assertEquals(DepthBias.NONE, lines.lastPipeline().state().raster().depthBias());
	}

	@Test
	void withoutTheWireframeCapabilityTheOverlayIsSkippedAndLinesAreFilled() {
		final NullDevice device = WireframeRendererTest.device(false);
		final WireframeRenderer overlay = new WireframeRenderer(WireframeRendererTest.VERTEX, WireframeRendererTest.FRAGMENT, true);
		final WireframeRenderer lines = new WireframeRenderer(WireframeRendererTest.VERTEX, WireframeRendererTest.FRAGMENT, false);
		try (Frame frame = device.beginFrame()) {
			try (ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
				final GpuBuffer[] streams = WireframeRendererTest.streams(device, WireframeRendererTest.VERTICES, true);
				for (int i = 0; i < 3; i++) {
					WireframeRendererTest.draw(overlay, view, streams, WireframeRendererTest.VERTICES, RenderMode.TRIANGLE);
				}
				assertFalse(view.hasBegun(), "the overlay draws nothing: filled, it would hide the fill");
				assertNull(overlay.lastPipeline());
				for (int i = 0; i < 3; i++) {
					WireframeRendererTest.draw(lines, view, streams, WireframeRendererTest.VERTICES, RenderMode.TRIANGLE);
				}
			}
		}
		assertEquals(3, device.drawCalls(), "the lines alone are drawn, filled");
		assertEquals(PolygonMode.FILL, lines.lastPipeline().state().raster().polygonMode());
		assertEquals(DepthBias.NONE, lines.lastPipeline().state().raster().depthBias());
	}

	@Test
	void aMeshTheProgramCannotReadIsNotDrawn() {
		final NullDevice device = WireframeRendererTest.device(true);
		final WireframeRenderer lines = new WireframeRenderer(WireframeRendererTest.VERTEX, WireframeRendererTest.FRAGMENT, false);
		try (Frame frame = device.beginFrame(); ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			// no colour stream, quads, nothing sent yet, no vertex
			WireframeRendererTest.draw(lines, view, WireframeRendererTest.streams(device, WireframeRendererTest.VERTICES, false),
					WireframeRendererTest.VERTICES, RenderMode.TRIANGLE);
			WireframeRendererTest.draw(lines, view, WireframeRendererTest.streams(device, WireframeRendererTest.VERTICES, true),
					WireframeRendererTest.VERTICES, RenderMode.QUAD);
			WireframeRendererTest.draw(lines, view, new GpuBuffer[4], WireframeRendererTest.VERTICES, RenderMode.TRIANGLE);
			WireframeRendererTest.draw(lines, view, WireframeRendererTest.streams(device, WireframeRendererTest.VERTICES, true), 0,
					RenderMode.TRIANGLE);
			assertFalse(view.hasBegun());
		}
		assertEquals(0, device.drawCalls());
	}

	@Test
	void noMoreVerticesThanTheStreamsHold() {
		final NullDevice device = WireframeRendererTest.device(true);
		final WireframeRenderer lines = new WireframeRenderer(WireframeRendererTest.VERTEX, WireframeRendererTest.FRAGMENT, false);
		try (Frame frame = device.beginFrame(); ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			// the count of the next data, the buffers of the last upload
			WireframeRendererTest.draw(lines, view, WireframeRendererTest.streams(device, 3, true), WireframeRendererTest.VERTICES,
					RenderMode.TRIANGLE);
		}
		assertEquals(3, device.drawnVertexCount());
	}

	@Test
	void aProgramWithoutLooseUniformIsReportedAndNeverDrawn() {
		final NullDevice device = WireframeRendererTest.device(true);
		final Uri vertex = new Uri("DATA", "noUniform.vert");
		final Uri fragment = new Uri("DATA", "noUniform.frag");
		device.registerProgram(vertex, fragment,
				new ProgramReflection(ShaderDialect.LEGACY, List.of(new VertexInput("in_position", 0, UniformType.VEC3)), List.of(), null));
		final WireframeRenderer lines = new WireframeRenderer(vertex, fragment, false);
		try (Frame frame = device.beginFrame(); ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			WireframeRendererTest.draw(lines, view, WireframeRendererTest.streams(device, WireframeRendererTest.VERTICES, true),
					WireframeRendererTest.VERTICES, RenderMode.TRIANGLE);
			WireframeRendererTest.draw(lines, view, WireframeRendererTest.streams(device, WireframeRendererTest.VERTICES, true),
					WireframeRendererTest.VERTICES, RenderMode.TRIANGLE);
			assertFalse(view.hasBegun());
		}
		assertEquals(0, device.drawCalls());
	}

	/** The 16 floats of a mat4 a draw wrote in the Draw block, in the block's order (columns). */
	private static float[] written(final WireframeRenderer renderer, final String name) {
		final UniformData data = renderer.lastDrawData();
		final UniformRef ref = renderer.lastPipeline().state().program().uniform(name);
		final float[] values = new float[16];
		for (int i = 0; i < 16; i++) {
			values[i] = data.data().get(ValueLayout.JAVA_FLOAT_UNALIGNED, ref.offset() + 4L * i);
		}
		return values;
	}

	/** A matrix of sixteen different values: a swap or a transposition of any two shows. */
	private static Matrix4f numbered(final int first) {
		return new Matrix4f(first, first + 1, first + 2, first + 3, first + 4, first + 5, first + 6, first + 7, first + 8, first + 9, first + 10,
				first + 11, first + 12, first + 13, first + 14, first + 15);
	}

	@Test
	void theCameraTheProjectionInZeroToOneAndTheTransformOfEachChunkAreWritten() {
		final NullDevice device = WireframeRendererTest.device(true);
		final WireframeRenderer lines = new WireframeRenderer(WireframeRendererTest.VERTEX, WireframeRendererTest.FRAGMENT, false);
		// asymmetric: aspect 1.5, near 0.5, far 800; the view and the transforms are numbered matrices
		final Matrix4f projection = Matrix4f.createMatrixPerspective(1f, 1.5f, 0.5f, 800f);
		final Matrix4f camera = WireframeRendererTest.numbered(1);
		final Matrix4f first = WireframeRendererTest.numbered(101);
		final Matrix4f second = WireframeRendererTest.numbered(201);
		final Light sun = new Light(Color.WHITE, new Vector3f(0, 100, 0), new Vector3f(1, 0, 0));
		try (Frame frame = device.beginFrame(); ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			final GpuBuffer[] streams = WireframeRendererTest.streams(device, WireframeRendererTest.VERTICES, true);
			lines.draw(view, streams, WireframeRendererTest.VERTICES, RenderMode.TRIANGLE, projection, camera, first, new Light[] { sun });
			assertArrayEquals(ClipSpace.zeroToOne(projection).asArrayTransposed(), WireframeRendererTest.written(lines, "in_matrixProjection"),
					"the projection in [0, 1]");
			assertFalse(Arrays.equals(projection.asArrayTransposed(), WireframeRendererTest.written(lines, "in_matrixProjection")),
					"not the facade's projection in [-1, 1]");
			assertArrayEquals(camera.asArrayTransposed(), WireframeRendererTest.written(lines, "in_matrixView"));
			assertArrayEquals(first.asArrayTransposed(), WireframeRendererTest.written(lines, "in_matrixTransformation"));
			// the next chunk: its own transform, the same camera and projection
			lines.draw(view, streams, WireframeRendererTest.VERTICES, RenderMode.TRIANGLE, projection, camera, second, new Light[] { sun });
			assertArrayEquals(second.asArrayTransposed(), WireframeRendererTest.written(lines, "in_matrixTransformation"));
			assertArrayEquals(camera.asArrayTransposed(), WireframeRendererTest.written(lines, "in_matrixView"));
			assertArrayEquals(ClipSpace.zeroToOne(projection).asArrayTransposed(), WireframeRendererTest.written(lines, "in_matrixProjection"));
		}
		assertEquals(2, device.drawCalls());
		// the depth row is the mean of the depth and w rows: the window depth does not move
		final Matrix4f converted = ClipSpace.zeroToOne(projection);
		assertEquals(0.5f * (projection.c3() + projection.c4()), converted.c3());
		assertNotEquals(projection.c3(), converted.c3());
	}

	@Test
	void aProgramWithAnotherSetThanTheLooseUniformsIsReportedAndNeverDrawn() {
		final NullDevice device = WireframeRendererTest.device(true);
		final Uri vertex = new Uri("DATA", "palette.vert");
		final Uri fragment = new Uri("DATA", "palette.frag");
		final BlockLayout draw = BlockLayout.builder("DrawUniforms").add("in_matrixTransformation", UniformType.MAT4)
				.add("in_matrixProjection", UniformType.MAT4).add("in_matrixView", UniformType.MAT4).build();
		// the draw block of set 2 is there, and a sampler in set 1 that nothing here binds
		device.registerProgram(vertex, fragment, new ProgramReflection(ShaderDialect.LEGACY,
				List.of(new VertexInput("in_position", 0, UniformType.VEC3), new VertexInput("in_color", 3, UniformType.VEC4)),
				List.of(new SetLayout(1, List.of(BindingLayout.textures(0, "in_palette", 1, TextureKind.TEXTURE_2D, false, 0))),
						new SetLayout(2, List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, draw, 16)))),
				null));
		final WireframeRenderer lines = new WireframeRenderer(vertex, fragment, false);
		try (Frame frame = device.beginFrame(); ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			for (int i = 0; i < 2; i++) {
				WireframeRendererTest.draw(lines, view, WireframeRendererTest.streams(device, WireframeRendererTest.VERTICES, true),
						WireframeRendererTest.VERTICES, RenderMode.TRIANGLE);
			}
			assertFalse(view.hasBegun(), "reported once, never drawn: no draw reaches the rules of the pass");
		}
		assertEquals(0, device.drawCalls());
		assertEquals(0, device.pipelineCount());
	}

	@Test
	void releaseGivesTheProgramAndItsPipelinesBack() {
		final NullDevice device = WireframeRendererTest.device(true);
		final WireframeRenderer lines = new WireframeRenderer(WireframeRendererTest.VERTEX, WireframeRendererTest.FRAGMENT, false);
		try (Frame frame = device.beginFrame(); ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			WireframeRendererTest.draw(lines, view, WireframeRendererTest.streams(device, WireframeRendererTest.VERTICES, true),
					WireframeRendererTest.VERTICES, RenderMode.TRIANGLE);
		}
		final PipelineState state = lines.lastPipeline().state();
		lines.release();
		assertNull(lines.lastPipeline());
		assertTrue(state.program().isDestroyed(), "the program goes to destroyLater");
		assertEquals(0, device.pipelineCount(), "and its pipelines with it");
	}
}
