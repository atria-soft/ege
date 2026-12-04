package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.imageio.ImageIO;

import org.atriasoft.ege.camera.Camera;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.nil.NullDevice;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The textures of the render API of the facade's PNG files, on the null device (lot R4.3c): a texture is asked of the next frame
 * again whenever it has none, after an error of the device as after a destroyed texture or a device that was replaced; only a
 * file that cannot be decoded is given up.
 */
class MipTextureTest {
	private static Uri png(final Path folder, final String name, final boolean alpha) throws IOException {
		final BufferedImage image = new BufferedImage(8, 4, alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
		image.setRGB(1, 1, 0x80FF4020);
		final Path file = folder.resolve(name);
		ImageIO.write(image, "png", file.toFile());
		return new Uri("FILE", file.toString());
	}

	private static void view(final NullDevice device, final Frame frame, final SceneDraw scene, final boolean begin, final Runnable inside) {
		try (ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 64, 64))) {
			scene.begin(pass, new SceneView("main", new Camera(), Matrix4f.createMatrixPerspective(1.2f, 1.5f, 0.5f, 400f), null), null);
			try {
				if (begin) {
					pass.encoder();
				}
				inside.run();
			} finally {
				scene.end();
			}
		}
	}

	@Test
	void aFailureInAPassIsTriedAgainOnTheNextFrame(@TempDir final Path folder) throws IOException {
		final NullDevice device = new NullDevice();
		final SceneDraw scene = new SceneDraw();
		final Uri file = MipTextureTest.png(folder, "a.png", true);
		final MipTexture texture = scene.mipTexture(file);
		try (Frame frame = device.beginFrame()) {
			// the levels need the encoder outside any pass: a view that opened before the texture was prepared makes the call fail
			MipTextureTest.view(device, frame, scene, true, () -> {
				texture.prepare(device, frame);
				assertNull(texture.texture(), "no texture from a failed try");
				assertFalse(texture.hasFailed(), "an error of the device is not a bad file");
				assertTrue(texture.needsPrepare(device));
			});
		}
		// the component asks again while it draws (the next frame): the texture is queued again, and made outside the pass
		try (Frame frame = device.beginFrame()) {
			assertSame(texture, scene.mipTexture(file));
			scene.prepare(device, frame);
			assertNotNull(texture.texture());
			assertFalse(texture.hasFailed());
			assertTrue(texture.hasAlpha());
			assertFalse(texture.needsPrepare(device));
			MipTextureTest.view(device, frame, scene, false, () -> assertNotNull(scene.mipTexture(file).texture()));
		}
	}

	@Test
	void aDestroyedTextureIsMadeAgain(@TempDir final Path folder) throws IOException {
		final NullDevice device = new NullDevice();
		final SceneDraw scene = new SceneDraw();
		final Uri file = MipTextureTest.png(folder, "b.png", false);
		final MipTexture texture = scene.mipTexture(file);
		final GpuTexture first;
		try (Frame frame = device.beginFrame()) {
			scene.prepare(device, frame);
			first = texture.texture();
			assertNotNull(first);
			assertFalse(texture.hasAlpha());
		}
		device.destroyLater(first);
		assertNull(texture.texture(), "a destroyed texture is no texture");
		try (Frame frame = device.beginFrame()) {
			scene.mipTexture(file);
			scene.prepare(device, frame);
			assertNotNull(texture.texture());
			assertNotSame(first, texture.texture());
		}
	}

	@Test
	void aReplacedDeviceGetsItsOwnTexture(@TempDir final Path folder) throws IOException {
		final NullDevice before = new NullDevice();
		final NullDevice after = new NullDevice();
		final SceneDraw scene = new SceneDraw();
		final Uri file = MipTextureTest.png(folder, "c.png", true);
		final MipTexture texture = scene.mipTexture(file);
		final GpuTexture first;
		try (Frame frame = before.beginFrame()) {
			scene.prepare(before, frame);
			first = texture.texture();
			assertNotNull(first);
			assertFalse(texture.needsPrepare(before));
			assertTrue(texture.needsPrepare(after), "made on another device");
		}
		try (Frame frame = after.beginFrame()) {
			// the view of the new device asks again: queued, then made for the device of the frame
			MipTextureTest.view(after, frame, scene, false, () -> assertSame(texture, scene.mipTexture(file)));
		}
		try (Frame frame = after.beginFrame()) {
			scene.prepare(after, frame);
			assertNotNull(texture.texture());
			assertNotSame(first, texture.texture());
			assertSame(after, texture.device());
			assertTrue(first.isDestroyed(), "the texture of the old device was given back");
		}
	}

	@Test
	void aFileThatCannotBeDecodedIsGivenUpForGood(@TempDir final Path folder) throws IOException {
		final NullDevice device = new NullDevice();
		final SceneDraw scene = new SceneDraw();
		final Path bad = folder.resolve("bad.png");
		Files.writeString(bad, "this is not a png");
		final Uri file = new Uri("FILE", bad.toString());
		final MipTexture texture = scene.mipTexture(file);
		try (Frame frame = device.beginFrame()) {
			scene.prepare(device, frame);
		}
		assertTrue(texture.hasFailed());
		assertNull(texture.texture());
		assertFalse(texture.needsPrepare(device), "a bad file is not asked again");
		try (Frame frame = device.beginFrame()) {
			assertSame(texture, scene.mipTexture(file));
			scene.prepare(device, frame);
		}
		assertTrue(texture.hasFailed());
	}

	@Test
	void anImageWithoutAlphaCullsTheBackFaces(@TempDir final Path folder) throws IOException {
		final SceneDraw scene = new SceneDraw();
		final MipTexture opaque = scene.mipTexture(MipTextureTest.png(folder, "opaque.png", false));
		final MipTexture translucent = scene.mipTexture(MipTextureTest.png(folder, "translucent.png", true));
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			scene.prepare(device, frame);
		}
		assertFalse(opaque.hasAlpha());
		assertEquals(CullMode.BACK, opaque.cull());
		assertTrue(translucent.hasAlpha());
		assertEquals(CullMode.NONE, translucent.cull());
	}
}
