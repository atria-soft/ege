package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.atriasoft.ege.camera.Camera;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.RenderTarget;
import org.atriasoft.gale.render.RenderTargetDesc;
import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.WindowTarget;
import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.gale.render.shader.ViewScene;
import org.junit.jupiter.api.Test;

/**
 * Set 0 of a view on the null device: the offsets of the {@code View} block are those of {@code gale:view_scene.glsl}
 * ({@link ViewScene}), the projection is written in [0, 1] (the one conversion point) and the matrices of the lights are not,
 * the maps a view does not have are a dummy depth map, and the set is made again when a map changes.
 */
class ViewSet0Test {
	private static final ValueLayout.OfFloat FLOAT = ValueLayout.JAVA_FLOAT_UNALIGNED;
	private static final ValueLayout.OfInt INT = ValueLayout.JAVA_INT_UNALIGNED;

	private static SceneView view() {
		final Camera camera = new Camera();
		camera.setPosition(new Vector3f(1, 2, 3));
		camera.setPitch(0.4f);
		return new SceneView("main", camera, Matrix4f.createMatrixPerspective(1.2f, 1.5f, 0.5f, 400f), new PixelRect(0, 0, 320, 200));
	}

	private static float[] floats(final UniformData block, final long offset, final int count) {
		final MemorySegment data = block.data();
		final float[] values = new float[count];
		for (int i = 0; i < count; i++) {
			values[i] = data.get(ViewSet0Test.FLOAT, offset + 4L * i);
		}
		return values;
	}

	private static GpuTexture map(final NullDevice device) {
		return RenderTarget.create(device, new RenderTargetDesc("map", 16, 16, List.of(), TextureFormat.DEPTH24, 1)).depth();
	}

	private static ViewSet0.Shadows shadows(final int casters, final int cascades, final List<GpuTexture> maps) {
		final List<Matrix4f> matrices = new ArrayList<>();
		for (int i = 0; i < casters * cascades; i++) {
			matrices.add(Matrix4f.createMatrixScale(i + 1, 2, 3));
		}
		return new ViewSet0.Shadows(casters, cascades, 1, matrices, new float[] { 10f, 30f }, maps);
	}

	@Test
	void theBlockIsTheOneOfViewSceneToTheByte() {
		assertEquals(972, ViewScene.view().size());
		assertEquals(0, ViewScene.view().member("in_matrixProjection").offset());
		assertEquals(64, ViewScene.view().member("in_matrixView").offset());
		assertEquals(128, ViewScene.view().member("in_lightSpaceMatrix").offset());
		assertEquals(64, ViewScene.view().member("in_lightSpaceMatrix").arrayStride());
		assertEquals(896, ViewScene.view().member("in_cascadeSplits").offset());
		assertEquals(16, ViewScene.view().member("in_cascadeSplits").arrayStride(), "std140: a float of an array takes 16 bytes");
		assertEquals(960, ViewScene.view().member("in_shadowCasterCount").offset());
		assertEquals(964, ViewScene.view().member("in_cascadeCount").offset());
		assertEquals(968, ViewScene.view().member("in_pcfHalfKernel").offset());
		final ViewSet0 set0 = new ViewSet0();
		assertEquals(0, set0.block().setIndex());
		assertEquals(0, set0.block().bindingIndex());
		assertEquals(972, set0.block().layout().size());
	}

	@Test
	void theProjectionIsWrittenInZeroToOneAndTheLightMatricesAreNot() {
		final ViewSet0 set0 = new ViewSet0();
		final SceneView view = ViewSet0Test.view();
		final ViewSet0.Shadows shadows = ViewSet0Test.shadows(1, 2, List.of());
		final UniformData block = set0.write(view, shadows);
		assertSame(block, set0.block());
		final float[] projection = ViewSet0Test.floats(block, 0, 16);
		assertArrayEquals(ClipSpace.zeroToOne(view.projection()).asArrayTransposed(), projection, 0f, "depth in [0, 1]");
		assertArrayEquals(view.projectionZeroToOne().asArrayTransposed(), projection, 0f);
		assertFalse(Arrays.equals(view.projection().asArrayTransposed(), projection), "converted once, not left in [-1, 1]");
		assertArrayEquals(view.camera().getConvertionMatrix().asArrayTransposed(), ViewSet0Test.floats(block, 64, 16), 0f);
		// the matrices of the lights are the engine's, in [-1, 1]: a receiver compares window depths
		assertArrayEquals(shadows.lightSpace().get(0).asArrayTransposed(), ViewSet0Test.floats(block, 128, 16), 0f);
		assertArrayEquals(shadows.lightSpace().get(1).asArrayTransposed(), ViewSet0Test.floats(block, 128 + 64, 16), 0f);
		// the others: the identity, whatever an earlier view left there
		assertArrayEquals(Matrix4f.IDENTITY.asArrayTransposed(), ViewSet0Test.floats(block, 128 + 2 * 64, 16), 0f);
		assertArrayEquals(Matrix4f.IDENTITY.asArrayTransposed(), ViewSet0Test.floats(block, 128 + 11 * 64, 16), 0f);
		assertEquals(10f, block.data().get(ViewSet0Test.FLOAT, 896));
		assertEquals(30f, block.data().get(ViewSet0Test.FLOAT, 896 + 16));
		assertEquals(0f, block.data().get(ViewSet0Test.FLOAT, 896 + 32));
		assertEquals(1, block.data().get(ViewSet0Test.INT, 960));
		assertEquals(2, block.data().get(ViewSet0Test.INT, 964));
		assertEquals(1, block.data().get(ViewSet0Test.INT, 968));
		// a second view without shadow: counts to 0, nothing of the first left in the matrices
		set0.write(view, ViewSet0.Shadows.none());
		assertEquals(0, block.data().get(ViewSet0Test.INT, 960));
		assertArrayEquals(Matrix4f.IDENTITY.asArrayTransposed(), ViewSet0Test.floats(block, 128, 16), 0f);
		assertEquals(0f, block.data().get(ViewSet0Test.FLOAT, 896));
	}

	@Test
	void aViewWithoutProjectionIsRefused() {
		final SceneView legacy = new SceneView("main", new Camera(), null, null);
		assertNull(legacy.projectionZeroToOne());
		assertThrows(IllegalStateException.class, () -> new ViewSet0().write(legacy, ViewSet0.Shadows.none()));
	}

	@Test
	void theMapsAViewDoesNotHaveAreADummyOfDepthOne() {
		final NullDevice device = new NullDevice();
		final ViewSet0 set0 = new ViewSet0();
		assertThrows(IllegalStateException.class, () -> set0.maps(ViewSet0.Shadows.none()), "no dummy before prepare");
		try (Frame frame = device.beginFrame()) {
			set0.prepare(device, frame);
			final long passes = device.passCount();
			assertEquals(1, passes, "the dummy is cleared to depth 1 in a pass of its own");
			set0.prepare(device, frame);
			assertEquals(passes, device.passCount(), "made once per device");
			final GpuTexture dummy = set0.dummyMap();
			assertEquals(TextureFormat.DEPTH24, dummy.desc().format());
			assertEquals(1, dummy.desc().width());
			final GpuTexture real = ViewSet0Test.map(device);
			final List<GpuTexture> maps = new ArrayList<>();
			maps.add(real);
			maps.add(null);
			final List<GpuTexture> textures = set0.maps(ViewSet0Test.shadows(1, 2, maps));
			assertEquals(ViewScene.SHADOW_MAPS, textures.size(), "a set of the API has all its members");
			assertSame(real, textures.get(0));
			assertSame(dummy, textures.get(1), "a map that is not there");
			for (int i = 2; i < ViewScene.SHADOW_MAPS; i++) {
				assertSame(dummy, textures.get(i));
			}
			assertEquals(ViewScene.SHADOW_MAPS, set0.maps(ViewSet0.Shadows.none()).size());
		}
	}

	@Test
	void prepareInsideAPassThrowsKeepsNothingAndClearsTheDummyWhenCalledAgainOutside() {
		final NullDevice device = new NullDevice();
		final ViewSet0 set0 = new ViewSet0();
		try (Frame frame = device.beginFrame()) {
			final WindowTarget window = frame.window();
			final int pending = device.pendingDestroyCount();
			final RenderPassEncoder held = frame.encoder().beginPass(new RenderPassDesc("held",
					List.of(new ColorAttachment(window.color(), LoadOp.LOAD, StoreOp.STORE, null, null)), null, null));
			assertThrows(IllegalStateException.class, () -> set0.prepare(device, frame), "a pass of its own cannot begin inside another one");
			assertNull(set0.dummyMap(), "a dummy that was not cleared is not kept");
			assertTrue(device.pendingDestroyCount() > pending, "the target made for it was given back (destroyLater)");
			assertThrows(IllegalStateException.class, () -> set0.maps(ViewSet0.Shadows.none()), "still no dummy");
			held.close();
			final long passes = device.passCount();
			set0.prepare(device, frame);
			assertEquals(passes + 1, device.passCount(), "the dummy is made again and cleared to depth 1 in a pass of its own");
			assertNotNull(set0.dummyMap());
			assertEquals(ViewScene.SHADOW_MAPS, set0.maps(ViewSet0.Shadows.none()).size());
		}
	}

	@Test
	void theSetIsMadeAgainWhenAMapChanges() {
		final NullDevice device = new NullDevice();
		final ViewSet0 set0 = new ViewSet0();
		try (Frame frame = device.beginFrame()) {
			set0.prepare(device, frame);
			final GpuTexture first = ViewSet0Test.map(device);
			final ViewSet0.Shadows shadows = ViewSet0Test.shadows(1, 1, List.of(first));
			final ResourceSet set = set0.resources(device, shadows);
			assertEquals(1, set0.setBuilds());
			assertSame(set, set0.resources(device, shadows), "the same maps: the same set");
			assertEquals(1, set0.setBuilds());
			assertEquals(2, set.bindings().size(), "the ring block and the maps");
			final ResourceBinding.Textures bound = (ResourceBinding.Textures) set.bindings().get(1);
			assertEquals(ViewScene.SHADOW_MAPS, bound.textures().size());
			assertSame(first, bound.textures().get(0));
			assertEquals(device.sampler(SamplerDesc.SHADOW), bound.sampler(), "sampled through the comparing sampler");
			// a resize made another texture: the set that sampled the old one is made again
			final GpuTexture second = ViewSet0Test.map(device);
			final ResourceSet again = set0.resources(device, ViewSet0Test.shadows(1, 1, List.of(second)));
			assertNotSame(set, again);
			assertEquals(2, set0.setBuilds());
			assertFalse(set.isDestroyed(), "kept: a view that alternates between two maps finds its set again");
			assertSame(set, set0.resources(device, shadows));
			assertEquals(2, set0.setBuilds());
			// the first map dies: the set that sampled it goes through destroyLater, at the next set made
			device.destroyLater(first);
			// no more caster: the dummy everywhere, another set
			set0.resources(device, ViewSet0.Shadows.none());
			assertEquals(3, set0.setBuilds());
			assertTrue(set.isDestroyed(), "the old set goes through destroyLater");
			// a map destroyed under a view that still lists it: the dummy takes its place instead of a dead texture
			device.destroyLater(second);
			final List<GpuTexture> textures = set0.maps(ViewSet0Test.shadows(1, 1, List.of(second)));
			assertEquals(set0.dummyMap(), textures.get(0));
			assertNotEquals(second, textures.get(0));
		}
	}

	@Test
	void theSetCanBeReleasedAndMadeAgain() {
		final NullDevice device = new NullDevice();
		final ViewSet0 set0 = new ViewSet0();
		try (Frame frame = device.beginFrame()) {
			set0.prepare(device, frame);
			final ResourceSet set = set0.resources(device, ViewSet0.Shadows.none());
			final GpuTexture dummy = set0.dummyMap();
			set0.release();
			assertTrue(set.isDestroyed());
			assertTrue(dummy.isDestroyed());
			assertNull(set0.dummyMap());
			set0.prepare(device, frame);
			assertNotSame(dummy, set0.dummyMap());
			assertNotSame(set, set0.resources(device, ViewSet0.Shadows.none()));
			assertEquals(2, set0.setBuilds(), "a new set at the next use");
		}
	}

	@Test
	void noEngineNoShadow() {
		final ViewSet0.Shadows none = ViewSet0.Shadows.of(null);
		assertEquals(0, none.casterCount());
		assertEquals(0, none.maps().size());
	}
}
