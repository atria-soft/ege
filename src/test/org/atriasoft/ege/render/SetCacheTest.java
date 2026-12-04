package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.List;

import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.nil.NullDevice;
import org.junit.jupiter.api.Test;

/** The sets of a drawer on the null device: one per key, a few of them kept, the others given back through destroyLater. */
class SetCacheTest {
	private static final SetLayout LAYOUT = new SetLayout(1, List.of(BindingLayout.textures(0, "in_textureBase", 1, TextureKind.TEXTURE_2D, false, 0)));

	private static GpuTexture texture(final NullDevice device, final String name) {
		return device.createTexture(new TextureDesc(name, TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 4, 4, 1, 1, 1, EnumSet.of(TextureUsage.SAMPLED)));
	}

	private static ResourceSet get(final SetCache cache, final NullDevice device, final GpuTexture texture) {
		return cache.get(device, SetCacheTest.LAYOUT, List.of(texture),
				() -> List.of(new ResourceBinding.Textures(0, List.of(texture), device.sampler(SamplerDesc.LINEAR_MIPMAP_REPEAT))));
	}

	@Test
	void aViewThatAlternatesBetweenTwoKeysMakesTwoSetsOnce() {
		final NullDevice device = new NullDevice();
		final SetCache cache = new SetCache();
		final GpuTexture first = SetCacheTest.texture(device, "first");
		final GpuTexture second = SetCacheTest.texture(device, "second");
		final ResourceSet a = SetCacheTest.get(cache, device, first);
		final ResourceSet b = SetCacheTest.get(cache, device, second);
		for (int i = 0; i < 10; i++) {
			assertSame(a, SetCacheTest.get(cache, device, first));
			assertSame(b, SetCacheTest.get(cache, device, second));
		}
		assertEquals(2, cache.builds(), "the insets swapping the maps do not make a set at every draw");
		assertEquals(2, cache.size());
		assertSame(b, cache.current());
		assertFalse(a.isDestroyed());
	}

	@Test
	void theCacheIsBoundedAndTheLeastRecentlyUsedGoesBackToTheDevice() {
		final NullDevice device = new NullDevice();
		final SetCache cache = new SetCache();
		final GpuTexture[] textures = new GpuTexture[SetCache.CAPACITY + 2];
		final ResourceSet[] sets = new ResourceSet[textures.length];
		for (int i = 0; i < textures.length; i++) {
			textures[i] = SetCacheTest.texture(device, "t" + i);
			sets[i] = SetCacheTest.get(cache, device, textures[i]);
			assertTrue(cache.size() <= SetCache.CAPACITY);
		}
		assertEquals(SetCache.CAPACITY, cache.size());
		assertTrue(sets[0].isDestroyed() && sets[1].isDestroyed(), "the oldest sets were given back (destroyLater)");
		assertFalse(sets[textures.length - 1].isDestroyed());
		// the one used last stays: asking for the second most recent, then a new key, evicts the oldest of the others
		final ResourceSet kept = SetCacheTest.get(cache, device, textures[SetCache.CAPACITY]);
		assertSame(sets[SetCache.CAPACITY], kept);
		SetCacheTest.get(cache, device, SetCacheTest.texture(device, "new"));
		assertFalse(kept.isDestroyed(), "recently used");
		assertTrue(sets[2].isDestroyed());
		cache.release();
		assertEquals(0, cache.size());
		assertTrue(sets[textures.length - 1].isDestroyed(), "release gives every set back");
	}

	@Test
	void aSetOfADestroyedTextureIsMadeAgainAndGivenBack() {
		final NullDevice device = new NullDevice();
		final SetCache cache = new SetCache();
		final GpuTexture texture = SetCacheTest.texture(device, "dying");
		final ResourceSet before = SetCacheTest.get(cache, device, texture);
		device.destroyLater(texture);
		final GpuTexture other = SetCacheTest.texture(device, "other");
		final ResourceSet after = SetCacheTest.get(cache, device, other);
		assertNotSame(before, after);
		assertTrue(before.isDestroyed(), "the set that sampled a destroyed texture went back to the device");
		assertEquals(1, cache.size());
	}
}
