package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.ValueLayout;
import java.util.EnumSet;

import org.atriasoft.ege.Ege;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.backend3d.FacadeMode;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.backend3d.OpenGL.Flag;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.CompareFunc;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.DepthBias;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.backend3d.PolygonMode;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureUsage;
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
 * The sky through gale's render API on the null device (lot R4.3d): the native program of the build ({@code skyboxNative}, its
 * real reflection), one indexed draw of the cube into the pass of the view, the state the facade draws it with, the Draw block
 * (projection in [0, 1], the view as given), the set of the cube map made again when the cube changes, and the fallback to the
 * facade (one warning) for a program that does not load.
 */
class SkyboxDrawerTest {
	private static final ValueLayout.OfFloat FLOAT = ValueLayout.JAVA_FLOAT_UNALIGNED;
	private static final Matrix4f PROJECTION = Matrix4f.createMatrixPerspective(1.2f, 1.5f, 0.5f, 400f);

	@BeforeAll
	static void libraries() {
		Gale.init();
		Ege.init();
	}

	private static GpuTexture cube(final NullDevice device, final String name) {
		return device.createTexture(new TextureDesc(name, TextureKind.CUBE, TextureFormat.RGBA8, 4, 4, 6, 1, 1,
				EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_DST)));
	}

	private static float float32(final SkyboxDrawer drawer, final String name, final int index) {
		final UniformRef ref = drawer.program().uniform(name);
		assertFalse(ref.isAbsent(), name);
		return drawer.drawData().data().get(SkyboxDrawerTest.FLOAT, ref.offset() + 4L * index);
	}

	@Test
	void oneIndexedDrawOfTheCubeIntoThePassOfTheView() {
		final NullDevice device = new NullDevice();
		final SkyboxDrawer drawer = new SkyboxDrawer();
		final GpuTexture cube = SkyboxDrawerTest.cube(device, "sky");
		final Matrix4f view = Matrix4f.createMatrixRotate(new Vector3f(0, 1, 0), 0.5f);
		try (Frame frame = device.beginFrame()) {
			try (ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
				assertTrue(drawer.usable(pass));
				assertTrue(drawer.draw(pass, cube, SkyboxDrawerTest.PROJECTION, view));
				assertEquals(1, pass.passCount(), "the sky is the first draw of the pass of the view");
			}
		}
		assertEquals(1, device.drawCalls());
		assertEquals(36, device.drawnVertexCount(), "12 triangles of the cube, by index");
		assertEquals(1, device.pipelineCount());
		// the Draw block: the projection as the render API gets it (depth in [0, 1]: z' = (z + w) / 2), the view as given
		final Matrix4f converted = ClipSpace.zeroToOne(SkyboxDrawerTest.PROJECTION);
		assertEquals(converted.a1(), SkyboxDrawerTest.float32(drawer, "in_matrixProjection", 0));
		assertEquals(converted.a3(), SkyboxDrawerTest.float32(drawer, "in_matrixProjection", 2));
		assertEquals(converted.a4(), SkyboxDrawerTest.float32(drawer, "in_matrixProjection", 3));
		assertEquals(view.a1(), SkyboxDrawerTest.float32(drawer, "in_matrixView", 0));
		assertEquals(view.a3(), SkyboxDrawerTest.float32(drawer, "in_matrixView", 2));
		drawer.release();
	}

	@Test
	void theStateIsTheOneTheFacadeAppliesToTheSky() {
		// the state the facade drew the sky with in the scene-check scene (read from the applied GL state with a probe, 3 frames:
		// blend off, no culling, depth test on, LEQUAL, written, filled): what the facade tracks once the 3D widget turned the depth
		// test on and the sky asked for LEQUAL
		final RenderApi before = FacadeMode.set(RenderApi.NONE);
		final boolean blend;
		final boolean depthTest;
		final boolean cullFace;
		final org.atriasoft.gale.backend3d.CompareFunc depthFunc;
		final boolean depthMask;
		final PolygonMode polygon;
		try {
			OpenGL.disable(Flag.flag_blend);
			OpenGL.enable(Flag.flag_depthTest);
			OpenGL.disable(Flag.flag_cullFace);
			OpenGL.depthMask(true);
			OpenGL.polygonMode(PolygonMode.FILL);
			OpenGL.depthFunc(org.atriasoft.gale.backend3d.CompareFunc.LEQUAL);
			OpenGL.updateAllFlags();
			blend = OpenGL.isEnabled(Flag.flag_blend);
			depthTest = OpenGL.isEnabled(Flag.flag_depthTest);
			cullFace = OpenGL.isEnabled(Flag.flag_cullFace);
			depthFunc = OpenGL.getDepthFunc();
			depthMask = OpenGL.isDepthMask();
			polygon = OpenGL.getPolygonMode();
			OpenGL.depthFunc(org.atriasoft.gale.backend3d.CompareFunc.LESS);
		} finally {
			FacadeMode.set(before);
		}
		final NullDevice device = new NullDevice();
		final SkyboxDrawer drawer = new SkyboxDrawer();
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			assertTrue(drawer.draw(pass, SkyboxDrawerTest.cube(device, "sky"), SkyboxDrawerTest.PROJECTION, Matrix4f.IDENTITY));
		}
		final PipelineState state = drawer.pipeline().state();
		assertEquals(Topology.TRIANGLES, state.topology());
		assertEquals(new DepthState(depthTest, depthMask, CompareFunc.LEQUAL), state.depth(), "the test on, LEQUAL, written");
		assertEquals(org.atriasoft.gale.backend3d.CompareFunc.LEQUAL, depthFunc);
		assertEquals(blend ? BlendState.ALPHA : BlendState.OPAQUE, state.blend(), "no blending");
		assertFalse(cullFace);
		assertEquals(CullMode.NONE, state.raster().cull());
		assertEquals(polygon.name(), state.raster().polygonMode().name(), "filled");
		assertEquals(DepthBias.NONE, state.raster().depthBias());
		assertEquals(1, state.vertexLayout().attributes().size(), "the position stream of the cube");
		drawer.release();
	}

	@Test
	void theSetOfTheCubeIsMadeAgainWhenTheCubeChangesAndNeverForTheSameOne() {
		final NullDevice device = new NullDevice();
		final SkyboxDrawer drawer = new SkyboxDrawer();
		final GpuTexture first = SkyboxDrawerTest.cube(device, "first");
		final GpuTexture second = SkyboxDrawerTest.cube(device, "second");
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			assertTrue(drawer.draw(pass, first, SkyboxDrawerTest.PROJECTION, Matrix4f.IDENTITY));
			assertTrue(drawer.draw(pass, first, SkyboxDrawerTest.PROJECTION, Matrix4f.IDENTITY));
			assertEquals(1, drawer.setBuilds(), "the same cube: the same set");
			assertTrue(drawer.draw(pass, second, SkyboxDrawerTest.PROJECTION, Matrix4f.IDENTITY));
			assertEquals(2, drawer.setBuilds(), "another cube: another set");
			// the cube of the first sky gone (a configuration set again): a destroyed texture is never bound
			device.destroyLater(second);
		}
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			assertFalse(drawer.draw(pass, second, SkyboxDrawerTest.PROJECTION, Matrix4f.IDENTITY), "a destroyed cube is not drawn");
		}
		assertEquals(3, device.drawCalls());
		drawer.release();
	}

	@Test
	void aCubeNotSentYetOrAViewWithoutPixelsDrawsNothing() {
		final NullDevice device = new NullDevice();
		final SkyboxDrawer drawer = new SkyboxDrawer();
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			assertFalse(drawer.draw(pass, null, SkyboxDrawerTest.PROJECTION, Matrix4f.IDENTITY), "no cube yet: asked again at the next frame");
			assertFalse(drawer.draw(pass, SkyboxDrawerTest.cube(device, "sky"), null, Matrix4f.IDENTITY), "no projection");
			assertFalse(pass.hasBegun(), "nothing was recorded");
		}
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 0, 0))) {
			assertFalse(drawer.usable(pass), "an empty view");
		}
		assertFalse(drawer.usable(null), "no pass of the view");
		assertEquals(0, device.drawCalls());
		drawer.release();
	}

	@Test
	void aNewDeviceMakesTheObjectsAgainAndReleaseGivesThemBack() {
		final NullDevice first = new NullDevice();
		final SkyboxDrawer drawer = new SkyboxDrawer();
		try (Frame frame = first.beginFrame(); ViewPass pass = ViewPass.open(first, frame, new PixelRect(0, 0, 64, 64))) {
			assertTrue(drawer.draw(pass, SkyboxDrawerTest.cube(first, "sky"), SkyboxDrawerTest.PROJECTION, Matrix4f.IDENTITY));
		}
		final Pipeline pipeline = drawer.pipeline();
		final NullDevice second = new NullDevice();
		try (Frame frame = second.beginFrame(); ViewPass pass = ViewPass.open(second, frame, new PixelRect(0, 0, 64, 64))) {
			assertTrue(drawer.draw(pass, SkyboxDrawerTest.cube(second, "sky"), SkyboxDrawerTest.PROJECTION, Matrix4f.IDENTITY));
		}
		assertNotSame(pipeline, drawer.pipeline(), "made again on the other device");
		assertEquals(1, second.drawCalls());
		// what the drawer holds on the device goes through destroyLater: the program, the two buffers and the set (the cube is the caller's)
		final int cubeAndSampler = second.liveObjectCount();
		drawer.release();
		for (int i = 0; i < 4; i++) {
			second.beginFrame().close();
		}
		assertTrue(second.liveObjectCount() < cubeAndSampler, "the objects of the drawer are given back");
		assertEquals(0, second.pendingDestroyCount());
		assertNull(drawer.pipeline());
	}

	@Test
	void aProgramThatDoesNotLoadIsTheFacadesWithOneWarning() {
		// a build without the native shaders: the device refuses the program; the closest thing a test can make is the drawer's own
		// program registered with a reflection that lacks the Draw block and the cube map
		final NullDevice device = new NullDevice();
		device.registerProgram(new Uri("DATA", "skyboxNative.vert", "ege"), new Uri("DATA", "skyboxNative.frag", "ege"),
				ProgramReflection.EMPTY);
		final SkyboxDrawer drawer = new SkyboxDrawer();
		final Logger logger = (Logger) LoggerFactory.getLogger(SkyboxDrawer.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 64, 64))) {
			for (int i = 0; i < 5; i++) {
				assertFalse(drawer.usable(pass), "the sky is drawn through the facade");
				assertFalse(drawer.draw(pass, SkyboxDrawerTest.cube(device, "sky" + i), SkyboxDrawerTest.PROJECTION, Matrix4f.IDENTITY));
			}
			assertFalse(pass.hasBegun(), "nothing was recorded");
		} finally {
			logger.detachAppender(appender);
		}
		assertEquals(0, device.drawCalls());
		final long warnings = appender.list.stream().filter(event -> event.getLevel() == Level.WARN).count();
		assertEquals(1, warnings, "one warning, not one per frame");
	}

	@Test
	void theCubeIsTheOneTheFacadeDrawsAndSeenFromInside() {
		final float[] vertices = SkyboxDrawer.cubeVertices();
		final int[] indices = SkyboxDrawer.cubeIndices();
		assertEquals(24, vertices.length, "8 vertices of the unit cube");
		assertEquals(36, indices.length, "12 triangles");
		// copies: nobody changes the cube of the others
		SkyboxDrawer.cubeVertices()[0] = 99f;
		assertEquals(-1f, SkyboxDrawer.cubeVertices()[0]);
		// every triangle is counter-clockwise seen from the centre of the cube (inside), as the facade's front faces
		for (int t = 0; t < indices.length; t += 3) {
			final float[] a = { vertices[indices[t] * 3], vertices[indices[t] * 3 + 1], vertices[indices[t] * 3 + 2] };
			final float[] b = { vertices[indices[t + 1] * 3], vertices[indices[t + 1] * 3 + 1], vertices[indices[t + 1] * 3 + 2] };
			final float[] c = { vertices[indices[t + 2] * 3], vertices[indices[t + 2] * 3 + 1], vertices[indices[t + 2] * 3 + 2] };
			final float nx = (b[1] - a[1]) * (c[2] - a[2]) - (b[2] - a[2]) * (c[1] - a[1]);
			final float ny = (b[2] - a[2]) * (c[0] - a[0]) - (b[0] - a[0]) * (c[2] - a[2]);
			final float nz = (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]);
			// the normal of a counter-clockwise triangle points to the viewer: toward the centre, so against the vertex
			assertTrue(nx * a[0] + ny * a[1] + nz * a[2] < 0f, "triangle " + t / 3 + " faces the inside");
		}
	}
}
