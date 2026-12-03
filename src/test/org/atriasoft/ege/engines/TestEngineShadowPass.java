package org.atriasoft.ege.engines;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import org.atriasoft.ege.Ege;
import org.atriasoft.ege.Environement;
import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.celestial.CelestialBody;
import org.atriasoft.ege.celestial.CelestialBodyType;
import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.WindowContext;
import org.atriasoft.gale.render.CommandEncoder;
import org.atriasoft.gale.render.DepthAttachment;
import org.atriasoft.gale.render.Filter;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.ReadbackTicket;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.TransientSlice;
import org.atriasoft.gale.render.WindowTarget;
import org.atriasoft.gale.render.nil.NullBackendProvider;
import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.gale.window.headless.HeadlessWindow;
import org.junit.jupiter.api.Test;

/**
 * The shadow maps on gale's render API (pilot 1 of R4, gale/doc/RENDER_API.md section 8), in a headless gale on the null
 * device: each cascade of the sun is a depth-only pass on its own DEPTH24 texture, cleared to 1 and stored; a new
 * resolution makes the textures again and gives the old ones to {@code destroyLater}; outside a frame nothing is drawn;
 * {@link EngineShadow#release()} gives the textures back.
 */
class TestEngineShadowPass {
	/** Frames drawn: the checks in the first, then enough for the textures given back to be destroyed. */
	private static final int FRAMES = 4;

	@Test
	void eachCascadeIsADepthOnlyPassOfTheRenderApiOnItsOwnTexture() {
		final List<GpuTexture> released = new ArrayList<>();
		final Throwable failure = runHeadless(context -> {
			if (!released.isEmpty()) {
				// checked in the first frame
				return;
			}
			final NullDevice device = (NullDevice) context.getRenderDevice();
			final RecordingFrame frame = new RecordingFrame(context.getFrame());
			final Environement env = new Environement();
			env.getCelestialSystem().addBody(new CelestialBody(CelestialBodyType.SUN, 0.0f, 0.3f, 1.0f, Color.WHITE, 1.0f, true));
			env.getCelestialSystem().update(0L);
			final EngineShadow shadow = env.getEngineShadow();
			final Camera camera = new Camera();
			final int cascades = shadow.getCascadeCount();
			final int resolution = shadow.getShadowMapResolution();

			final long passesBefore = device.passCount();
			shadow.renderMaps(camera, device, frame);
			assertEquals(cascades, device.passCount() - passesBefore, "one pass per cascade");
			assertEquals(1, shadow.getActiveShadowCasterCount(), "the sun casts");
			final List<GpuTexture> first = TestEngineShadowPass.checkDepthPasses(frame.passes(), cascades, resolution);
			for (int i = 0; i < cascades; i++) {
				assertSame(first.get(i), shadow.getCascade(0, i).getResources().getDepthTexture(), "the pass draws into the map of its cascade");
				assertEquals(-1, shadow.getShadowTextureId(i), "no OpenGL name for the receivers of the facade under the null device");
			}

			// a new resolution: new textures, the old ones destroyed once the frames in flight are over
			frame.passes().clear();
			shadow.setShadowMapResolution(resolution / 2);
			shadow.renderMaps(camera, device, frame);
			final List<GpuTexture> second = TestEngineShadowPass.checkDepthPasses(frame.passes(), cascades, resolution / 2);
			for (int i = 0; i < cascades; i++) {
				assertNotSame(first.get(i), second.get(i), "made again at the new size");
				assertTrue(first.get(i).isDestroyed(), "the texture of the old size goes to destroyLater");
			}

			// a size the device cannot make, or no size at all: no pass, no shadow, nothing thrown (the maps of the cascades go
			// with the failed attempt: ensureSize destroys the textures before the device refuses)
			final long passesRefused = device.passCount();
			shadow.setShadowMapResolution(device.capabilities().maxTextureSize() * 2);
			shadow.renderMaps(camera, device, frame);
			assertEquals(0, shadow.getActiveShadowCasterCount(), "a map above the size limit: no shadow");
			shadow.setShadowMapResolution(0);
			shadow.renderMaps(camera, device, frame);
			assertEquals(0, shadow.getActiveShadowCasterCount(), "a map of no size: no shadow");
			assertEquals(passesRefused, device.passCount(), "no pass begun for them");
			for (final GpuTexture texture : second) {
				assertTrue(texture.isDestroyed(), "the refused size took the maps of the cascades");
			}

			// outside a frame of the device: no pass, no shadow
			final long passesOutside = device.passCount();
			shadow.renderMaps(camera, null, null);
			assertEquals(passesOutside, device.passCount(), "no pass outside a frame");
			assertEquals(0, shadow.getActiveShadowCasterCount(), "no shadow outside a frame");

			// back to a size the device makes: the maps are drawn again, and release() is what gives them back
			frame.passes().clear();
			shadow.setShadowMapResolution(resolution);
			shadow.renderMaps(camera, device, frame);
			assertEquals(1, shadow.getActiveShadowCasterCount(), "the maps are made again once the size is right");
			final List<GpuTexture> third = TestEngineShadowPass.checkDepthPasses(frame.passes(), cascades, resolution);
			for (int i = 0; i < cascades; i++) {
				assertNotNull(shadow.getCascade(0, i).getResources().getDepthTexture(), "a map to give back");
				assertSame(third.get(i), shadow.getCascade(0, i).getResources().getDepthTexture());
				assertFalse(third.get(i).isDestroyed(), "alive before release()");
			}
			shadow.release();
			for (final GpuTexture texture : third) {
				assertTrue(texture.isDestroyed(), "release() gives the maps back");
			}
			released.addAll(first);
			released.addAll(second);
			released.addAll(third);
		}, context -> {
			if (context.getFrame().index() < TestEngineShadowPass.FRAMES) {
				return;
			}
			final NullDevice device = (NullDevice) context.getRenderDevice();
			for (final GpuTexture texture : released) {
				assertTrue(device.isReleased(texture), "destroyed once the frames in flight are over: " + texture.label());
			}
		});
		assertNull(failure, () -> "the checks failed: " + failure);
		assertFalse(released.isEmpty(), "the first frame ran its checks");
	}

	@Test
	void theMapsDrawnAheadOfAViewAreTheOnesOfItsRender() {
		final boolean[] checked = { false };
		final Throwable failure = runHeadless(context -> {
			if (checked[0]) {
				return;
			}
			final NullDevice device = (NullDevice) context.getRenderDevice();
			final Environement env = new Environement();
			env.getCelestialSystem().addBody(new CelestialBody(CelestialBodyType.SUN, 0.0f, 0.3f, 1.0f, Color.WHITE, 1.0f, true));
			env.getCelestialSystem().update(0L);
			final Camera camera = new Camera();
			env.addCamera("default", camera);
			final EngineShadow shadow = env.getEngineShadow();
			final int cascades = shadow.getCascadeCount();
			final long start = device.passCount();

			env.renderShadowMaps("default");
			assertEquals(start + cascades, device.passCount(), "drawn before the view");
			assertEquals(1, shadow.getActiveShadowCasterCount());
			shadow.render(20L, camera);
			assertEquals(start + cascades, device.passCount(), "the render of the view (Environement.render) draws nothing more");
			assertEquals(1, shadow.getActiveShadowCasterCount(), "and keeps the maps drawn ahead");
			shadow.render(20L, camera);
			assertEquals(start + 2 * cascades, device.passCount(), "used once: the next render draws again");

			shadow.renderAhead(camera);
			shadow.render(20L, new Camera());
			assertEquals(start + 4 * cascades, device.passCount(), "another camera (an inset view) draws its own");
			shadow.render(20L, camera);
			assertEquals(start + 5 * cascades, device.passCount(), "after it, the maps drawn ahead are not taken for the view's");

			env.renderShadowMaps("unknown");
			assertEquals(start + 5 * cascades, device.passCount(), "no camera of that name: nothing drawn");
			shadow.release();
			checked[0] = true;
		});
		assertNull(failure, () -> "the checks failed: " + failure);
		assertTrue(checked[0], "the first frame ran its checks");
	}

	@Test
	void aDrawThatThrowsLeavesNoShadowForTheReceivers() {
		final boolean[] checked = { false };
		final Throwable failure = runHeadless(context -> {
			if (checked[0]) {
				return;
			}
			final NullDevice device = (NullDevice) context.getRenderDevice();
			final RecordingFrame frame = new RecordingFrame(context.getFrame());
			final Environement env = new Environement();
			env.getCelestialSystem().addBody(new CelestialBody(CelestialBodyType.SUN, 0.0f, 0.3f, 1.0f, Color.WHITE, 1.0f, true));
			env.getCelestialSystem().update(0L);
			final EngineShadow shadow = env.getEngineShadow();
			final Camera camera = new Camera();
			shadow.renderMaps(camera, device, frame);
			assertEquals(1, shadow.getActiveShadowCasterCount(), "the maps are drawn");
			final ShadowCaster failing = () -> {
				throw new IllegalStateException("a caster that fails");
			};
			shadow.addShadowCaster(failing);
			assertThrows(IllegalStateException.class, () -> shadow.renderMaps(camera, device, frame));
			assertEquals(0, shadow.getActiveShadowCasterCount(), "the maps are not complete: the receivers sample none of them");
			shadow.removeShadowCaster(failing);
			shadow.renderMaps(camera, device, frame);
			assertEquals(1, shadow.getActiveShadowCasterCount(), "the next frame draws them again");
			shadow.release();
			checked[0] = true;
		});
		assertNull(failure, () -> "the checks failed: " + failure);
		assertTrue(checked[0], "the first frame ran its checks");
	}

	/** Check the passes of one round: depth only, cleared to 1, stored, each on its own DEPTH24 texture; gives the textures. */
	private static List<GpuTexture> checkDepthPasses(final List<RenderPassDesc> passes, final int cascades, final int resolution) {
		assertEquals(cascades, passes.size(), "passes recorded");
		final List<GpuTexture> textures = new ArrayList<>();
		final Set<GpuTexture> distinct = new HashSet<>();
		for (final RenderPassDesc pass : passes) {
			assertTrue(pass.colors().isEmpty(), "depth only: " + pass);
			assertNull(pass.area(), "the whole map");
			final DepthAttachment depth = pass.depth();
			assertEquals(LoadOp.CLEAR, depth.load());
			assertEquals(1.0f, depth.clearDepth());
			assertEquals(StoreOp.STORE, depth.store(), "the receivers sample it after the pass");
			assertNull(depth.resolveTo());
			final GpuTexture texture = depth.view().texture();
			assertEquals(TextureFormat.DEPTH24, texture.desc().format());
			assertEquals(resolution, texture.desc().width());
			assertEquals(resolution, texture.desc().height());
			assertEquals(1, texture.desc().samples());
			assertTrue(texture.desc().usage().containsAll(Set.of(TextureUsage.DEPTH_TARGET, TextureUsage.SAMPLED)), "a sampled depth target");
			textures.add(texture);
			distinct.add(texture);
		}
		assertEquals(cascades, distinct.size(), "a texture per cascade");
		return textures;
	}

	/**
	 * Run a headless gale on the null device for {@link #FRAMES} frames, giving each frame to {@code checks} in turn.
	 * @return the first failure of a check, null when they all passed
	 */
	@SafeVarargs
	private static Throwable runHeadless(final Consumer<GaleContext>... checks) {
		final GaleContext before = GaleContext.getContext();
		final String name = Thread.currentThread().getName();
		final Throwable[] failure = { null };
		final GaleApplication application = new GaleApplication() {
			@Override
			public void onDraw(final GaleContext context) {
				try {
					for (final Consumer<GaleContext> check : checks) {
						check.accept(context);
					}
				} catch (final RuntimeException | Error ex) {
					failure[0] = ex;
					context.stop(-1);
					return;
				}
				if (context.getFrame().index() >= TestEngineShadowPass.FRAMES) {
					context.stop(0);
					return;
				}
				markDrawingIsNeeded();
			}
		};
		application.setSize(new Vector2f(64, 64));
		try {
			Gale.init();
			Ege.init();
			final int code = assertTimeoutPreemptively(Duration.ofSeconds(60),
					() -> new WindowContext(application, new String[0], new NullBackendProvider(), new HeadlessWindow()).run());
			if (failure[0] == null && code != 0) {
				failure[0] = new AssertionError("exit code " + code);
			}
		} finally {
			Thread.currentThread().setName(name);
			GaleContext.setContext(before);
		}
		return failure[0];
	}

	/** A frame of the device whose encoder records the description of each pass it begins. */
	private static final class RecordingFrame implements Frame {
		private final Frame frame;
		private final List<RenderPassDesc> passes = new ArrayList<>();

		RecordingFrame(final Frame frame) {
			this.frame = frame;
		}

		List<RenderPassDesc> passes() {
			return this.passes;
		}

		@Override
		public long index() {
			return this.frame.index();
		}

		@Override
		public WindowTarget window() {
			return this.frame.window();
		}

		@Override
		public CommandEncoder encoder() {
			final CommandEncoder encoder = this.frame.encoder();
			return new CommandEncoder() {
				@Override
				public RenderPassEncoder beginPass(final RenderPassDesc desc) {
					RecordingFrame.this.passes.add(desc);
					return encoder.beginPass(desc);
				}

				@Override
				public void copyBuffer(final GpuBuffer source, final long sourceOffset, final GpuBuffer target, final long targetOffset,
						final long size) {
					encoder.copyBuffer(source, sourceOffset, target, targetOffset, size);
				}

				@Override
				public void copyTexture(final TextureView source, final PixelRect rect, final TextureView target, final int x, final int y) {
					encoder.copyTexture(source, rect, target, x, y);
				}

				@Override
				public void blit(final TextureView source, final PixelRect sourceRect, final TextureView target, final PixelRect targetRect,
						final Filter filter) {
					encoder.blit(source, sourceRect, target, targetRect, filter);
				}

				@Override
				public void generateMipmaps(final GpuTexture texture) {
					encoder.generateMipmaps(texture);
				}

				@Override
				public ReadbackTicket readback(final TextureView source, final PixelRect rect) {
					return encoder.readback(source, rect);
				}

				@Override
				public void pushDebugGroup(final String label) {
					encoder.pushDebugGroup(label);
				}

				@Override
				public void popDebugGroup() {
					encoder.popDebugGroup();
				}
			};
		}

		@Override
		public TransientSlice transientVertices(final long bytes) {
			return this.frame.transientVertices(bytes);
		}

		@Override
		public TransientSlice transientIndices(final long bytes) {
			return this.frame.transientIndices(bytes);
		}

		@Override
		public TransientSlice transientUniforms(final long bytes) {
			return this.frame.transientUniforms(bytes);
		}

		@Override
		public void captureWindow(final Consumer<PixelData> consumer) {
			this.frame.captureWindow(consumer);
		}

		@Override
		public void close() {
			this.frame.close();
		}
	}
}
