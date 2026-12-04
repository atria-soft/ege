package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;

import org.atriasoft.ege.Ege;
import org.atriasoft.etk.Uri;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.CompareFunc;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.DeviceCapabilities;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.nil.NullDevice;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * The thumbnails of the shadow maps through gale's render API on the null device (lot R4.3f): the native program of the build
 * ({@code fullscreenQuadNative} and {@code debugDepthNative}, their real reflection), one draw of the quad per map, an overlay
 * state, the set of each map made once, the viewport given back, and what is not drawn.
 */
class DepthThumbnailDrawerTest {
	@BeforeAll
	static void libraries() {
		Gale.init();
		Ege.init();
	}

	private static GpuTexture map(final NullDevice device, final String name) {
		return device.createTexture(new TextureDesc(name, TextureKind.TEXTURE_2D, TextureFormat.DEPTH32F, 64, 64, 1, 1, 1,
				EnumSet.of(TextureUsage.SAMPLED, TextureUsage.DEPTH_TARGET)));
	}

	@Test
	void oneDrawOfTheQuadPerMapIntoThePassOfTheView() {
		final NullDevice device = new NullDevice();
		final DepthThumbnailDrawer drawer = new DepthThumbnailDrawer();
		final GpuTexture first = DepthThumbnailDrawerTest.map(device, "first");
		final GpuTexture second = DepthThumbnailDrawerTest.map(device, "second");
		try (Frame frame = device.beginFrame()) {
			try (ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 960, 540))) {
				assertTrue(drawer.usable(pass));
				assertTrue(drawer.draw(pass, first, new PixelRect(350, 10, 600, 600)));
				assertTrue(drawer.draw(pass, second, new PixelRect(350, 620, 600, 600)));
				drawer.finish(pass);
				assertEquals(1, pass.passCount());
			}
		}
		assertEquals(2, device.drawCalls());
		assertEquals(12, device.drawnVertexCount(), "two triangles per map");
		assertEquals(1, device.pipelineCount());
		assertEquals(2, drawer.setBuilds(), "one set per map");
		drawer.release();
	}

	@Test
	void theStateIsAnOverlayAndTheSetOfAMapIsMadeOnce() {
		final NullDevice device = new NullDevice();
		final DepthThumbnailDrawer drawer = new DepthThumbnailDrawer();
		final GpuTexture map = DepthThumbnailDrawerTest.map(device, "map");
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 960, 540))) {
			for (int i = 0; i < 3; i++) {
				assertTrue(drawer.draw(pass, map, new PixelRect(0, 0, 100, 100)));
			}
		}
		assertEquals(1, drawer.setBuilds(), "the same map: the same set");
		final PipelineState state = drawer.pipeline().state();
		assertEquals(Topology.TRIANGLES, state.topology());
		assertEquals(new DepthState(false, false, CompareFunc.LESS), state.depth(), "no test, no write");
		assertEquals(BlendState.OPAQUE, state.blend());
		assertEquals(CullMode.NONE, state.raster().cull());
		assertEquals(2, state.vertexLayout().attributes().size(), "a position and a texture coordinate");
		drawer.release();
	}

	@Test
	void theViewportIsTheRectangleOfTheThumbnailAndTheViewsOnceFinished() {
		final NullDevice device = new NullDevice();
		final DepthThumbnailDrawer drawer = new DepthThumbnailDrawer();
		final GpuTexture map = DepthThumbnailDrawerTest.map(device, "map");
		final PixelRect view = new PixelRect(0, 0, 960, 540);
		final PixelRect thumbnail = new PixelRect(350, 10, 600, 400);
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, view)) {
			assertNull(drawer.lastViewport());
			assertTrue(drawer.draw(pass, map, thumbnail));
			assertEquals(thumbnail, drawer.lastViewport(), "the viewport of the pass is the rectangle");
			drawer.finish(pass);
			assertEquals(view, drawer.lastViewport(), "given back to the view");
		}
		drawer.release();
	}

	@Test
	void aDeviceThatFiltersTheDepthFormatLinearlyReadsTheMapLinearlyAndAnyOtherNearest() {
		// the null device filters colour formats only: a depth map is read nearest
		final NullDevice plain = new NullDevice();
		final DepthThumbnailDrawer nearest = new DepthThumbnailDrawer();
		try (Frame frame = plain.beginFrame(); ViewPass pass = ViewPass.open(plain, frame, new PixelRect(0, 0, 320, 200))) {
			assertTrue(nearest.draw(pass, DepthThumbnailDrawerTest.map(plain, "map"), new PixelRect(0, 0, 100, 100)));
			assertEquals(SamplerDesc.NEAREST_CLAMP, nearest.sampler(DepthThumbnailDrawerTest.map(plain, "again")));
		}
		nearest.release();
		// a device that says it filters DEPTH32F linearly
		final DeviceCapabilities caps = NullDevice.defaultCapabilities();
		final java.util.Set<TextureFormat> withDepth = EnumSet.copyOf(caps.linearFilterFormats());
		withDepth.add(TextureFormat.DEPTH32F);
		final NullDevice filtering = new NullDevice(new DeviceCapabilities(caps.backend(), caps.apiVersion(), caps.deviceName(),
				caps.framesInFlight(), caps.maxTextureSize(), caps.maxSamples(), caps.maxPushConstantBytes(), caps.maxUniformBlockBytes(),
				caps.uniformOffsetAlignment(), caps.maxSamplersPerStage(), caps.wireframe(), caps.wideLines(), caps.depthBiasClamp(),
				caps.maxAnisotropy(), caps.colorTargetFormats(), caps.depthFormats(), caps.depthResolves(), caps.sampleCounts(),
				caps.blendableFormats(), caps.blitSourceFormats(), caps.blitTargetFormats(), withDepth));
		final DepthThumbnailDrawer linear = new DepthThumbnailDrawer();
		try (Frame frame = filtering.beginFrame(); ViewPass pass = ViewPass.open(filtering, frame, new PixelRect(0, 0, 320, 200))) {
			final GpuTexture map = DepthThumbnailDrawerTest.map(filtering, "map");
			assertTrue(linear.draw(pass, map, new PixelRect(0, 0, 100, 100)));
			assertEquals(SamplerDesc.LINEAR_CLAMP, linear.sampler(map));
		}
		linear.release();
	}

	@Test
	void anAbsentOrDestroyedMapOrAViewWithoutPixelsDrawsNothing() {
		final NullDevice device = new NullDevice();
		final DepthThumbnailDrawer drawer = new DepthThumbnailDrawer();
		final GpuTexture gone = DepthThumbnailDrawerTest.map(device, "gone");
		device.destroyLater(gone);
		try (Frame frame = device.beginFrame()) {
			try (ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 960, 540))) {
				assertFalse(drawer.draw(pass, null, new PixelRect(0, 0, 100, 100)));
				assertFalse(pass.hasBegun(), "nothing was recorded");
			}
			try (ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 0, 0))) {
				assertFalse(drawer.usable(pass), "an empty view");
				assertFalse(drawer.draw(pass, DepthThumbnailDrawerTest.map(device, "map"), new PixelRect(0, 0, 100, 100)));
			}
		}
		for (int i = 0; i < 4; i++) {
			device.beginFrame().close();
		}
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 960, 540))) {
			assertFalse(drawer.draw(pass, gone, new PixelRect(0, 0, 100, 100)), "a destroyed map is not drawn");
		}
		assertFalse(drawer.usable(null), "no pass of the view");
		assertEquals(0, device.drawCalls());
		drawer.release();
	}

	@Test
	void aNewDeviceMakesTheObjectsAgainAndReleaseGivesThemBack() {
		final NullDevice first = new NullDevice();
		final DepthThumbnailDrawer drawer = new DepthThumbnailDrawer();
		try (Frame frame = first.beginFrame(); ViewPass pass = ViewPass.open(first, frame, new PixelRect(0, 0, 64, 64))) {
			assertTrue(drawer.draw(pass, DepthThumbnailDrawerTest.map(first, "map"), new PixelRect(0, 0, 32, 32)));
		}
		final Pipeline pipeline = drawer.pipeline();
		final NullDevice second = new NullDevice();
		try (Frame frame = second.beginFrame(); ViewPass pass = ViewPass.open(second, frame, new PixelRect(0, 0, 64, 64))) {
			assertTrue(drawer.draw(pass, DepthThumbnailDrawerTest.map(second, "map"), new PixelRect(0, 0, 32, 32)));
		}
		assertNotSame(pipeline, drawer.pipeline(), "made again on the other device");
		final int live = second.liveObjectCount();
		drawer.release();
		for (int i = 0; i < 4; i++) {
			second.beginFrame().close();
		}
		assertTrue(second.liveObjectCount() < live, "the objects of the drawer are given back");
		assertNull(drawer.pipeline());
	}

	@Test
	void aProgramThatDoesNotLoadIsNotDrawnWithOneWarning() {
		final NullDevice device = new NullDevice();
		device.registerProgram(new Uri("DATA", "postprocess/fullscreenQuadNative.vert", "ege"), new Uri("DATA", "shadow/debugDepthNative.frag", "ege"),
				ProgramReflection.EMPTY);
		final DepthThumbnailDrawer drawer = new DepthThumbnailDrawer();
		final Logger logger = (Logger) LoggerFactory.getLogger(DepthThumbnailDrawer.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 64, 64))) {
			for (int i = 0; i < 5; i++) {
				assertFalse(drawer.usable(pass));
				assertFalse(drawer.draw(pass, DepthThumbnailDrawerTest.map(device, "map" + i), new PixelRect(0, 0, 32, 32)));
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
