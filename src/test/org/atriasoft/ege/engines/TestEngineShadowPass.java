package org.atriasoft.ege.engines;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.ValueLayout;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Consumer;

import org.atriasoft.ege.Ege;
import org.atriasoft.ege.Environement;
import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.Entity;
import org.atriasoft.ege.components.ComponentPosition;
import org.atriasoft.ege.components.ComponentStaticMesh;
import org.atriasoft.ege.render.ClipSpace;
import org.atriasoft.ege.shadow.ShadowDepthDraw;
import org.atriasoft.ege.celestial.CelestialBody;
import org.atriasoft.ege.celestial.CelestialBodyType;
import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Transform3D;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.backend3d.OpenGL.Flag;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.WindowContext;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.CommandEncoder;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.DepthBias;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.DepthAttachment;
import org.atriasoft.gale.render.Filter;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.IndexType;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.PolygonMode;
import org.atriasoft.gale.render.ReadbackTicket;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.UniformRef;
import org.atriasoft.gale.render.VertexAttribute;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.VertexFormat;
import org.atriasoft.gale.render.VertexLayout;
import org.atriasoft.gale.render.TransientSlice;
import org.atriasoft.gale.render.WindowTarget;
import org.atriasoft.gale.render.nil.NullBackendProvider;
import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.gale.window.headless.HeadlessWindow;
import org.atriasoft.loader3d.resources.ResourceStaticColoredMesh;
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
			env.passes();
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
			final long first = device.passCount();

			env.renderShadowMaps("default");
			// the cascades, and once the pass that makes the dummy shadow map of the components of the render API (render.prepare)
			assertEquals(first + cascades + 1, device.passCount(), "drawn before the view");
			final long start = first + 1;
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
			env.passes();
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

	/**
	 * The casters of the render API (lot R4.3b): the mesh of an entity and a {@link ShadowCaster} that draws through
	 * {@link ShadowDepthDraw} are recorded into the pass of each cascade, with the pipelines of the depth program (one per
	 * vertex layout and topology, a depth bias of 1 and 1, no culling, depth test LESS with write, no colour), the light
	 * matrix of the receivers, depth in [-1, 1] (the depth program converts it after the product, as the facade's viewport
	 * transform does: a matrix converted on the CPU rounds otherwise), and the transformation as push constants. A caster
	 * of the facade in the same pass comes after them.
	 */
	@Test
	void theCastersOfTheRenderApiAreRecordedWithTheDepthBiasAndThePushConstantsBeforeThoseOfTheFacade() {
		final boolean[] checked = { false };
		final Object[] scene = new Object[2];
		final List<String> log = new ArrayList<>();
		final Throwable failure = runHeadless(context -> {
			if (checked[0]) {
				return;
			}
			final NullDevice device = (NullDevice) context.getRenderDevice();
			if (scene[0] == null) {
				final Environement env = new Environement();
				env.getCelestialSystem().addBody(new CelestialBody(CelestialBodyType.SUN, 0.0f, 0.3f, 1.0f, Color.WHITE, 1.0f, true));
				env.getCelestialSystem().update(0L);
				// the mesh of an entity: one indexed triangle, sent to the device by the update of the next frame
				final Entity entity = new Entity(env);
				entity.addComponent(new ComponentPosition(new Transform3D(new Vector3f(1.0f, 2.0f, 3.0f))));
				entity.addComponent(new ComponentStaticMesh(ResourceStaticColoredMesh.create(new float[] { 0, 0, 0, 1, 0, 0, 0, 1, 0 },
						new float[] { 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1 }, null, new int[] { 0, 1, 2 }, Topology.TRIANGLES)));
				env.addEntity(entity);
				final GpuBuffer positions = device.createBuffer(
						new BufferDesc("caster", 128, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.DYNAMIC), null);
				final ApiCaster api = new ApiCaster(positions, log);
				env.getEngineShadow().addShadowCaster(api);
				env.getEngineShadow().addShadowCaster(() -> log.add("facade"));
				scene[0] = env;
				scene[1] = api;
				return;
			}
			if (context.getFrame().index() < 2) {
				return;
			}
			checked[0] = true;
			final Environement env = (Environement) scene[0];
			env.passes();
			final EngineShadow shadow = env.getEngineShadow();
			final int cascades = shadow.getCascadeCount();
			final RecordingFrame frame = new RecordingFrame(context.getFrame(), log);
			final long pipelinesBefore = device.pipelineCount();
			log.clear();
			shadow.renderMaps(new Camera(), device, frame);
			assertEquals(1, shadow.getActiveShadowCasterCount());

			// per cascade: the entity mesh (indexed, 3 indices), the caster of the render API (4 vertices as lines), then the facade
			final List<String> expected = new ArrayList<>();
			for (int i = 0; i < cascades; i++) {
				expected.addAll(List.of("pipeline TRIANGLES [0]", "push", "drawIndexed 3", "pipeline LINES [0]", "push", "draw 4", "facade"));
			}
			assertEquals(expected, log, "the casters of the render API first, in the order of the pass, then the facade's");
			assertEquals(2, device.pipelineCount() - pipelinesBefore, "a pipeline per layout and topology, shared by the cascades");

			final List<Pipeline> pipelines = frame.pipelines();
			assertEquals(2 * cascades, pipelines.size());
			for (final Pipeline pipeline : pipelines) {
				final PipelineState state = pipeline.state();
				assertEquals(new DepthBias(1f, 1f, 0f), state.raster().depthBias(), "the facade's polygonOffset(1, 1)");
				assertEquals(CullMode.NONE, state.raster().cull());
				assertEquals(PolygonMode.FILL, state.raster().polygonMode());
				assertEquals(DepthState.LESS_WRITE, state.depth());
				assertEquals(BlendState.OPAQUE, state.blend());
				assertEquals(1, state.vertexLayout().attributes().size(), "the program reads the position only");
				assertEquals(0, state.vertexLayout().attributes().get(0).location());
				assertEquals(128, state.program().reflection().pushConstants().size(), "the two matrices, the limit Vulkan guarantees");
			}
			assertSame(pipelines.get(0), pipelines.get(2), "the mesh of the entity uses the same pipeline in each cascade");
			assertNotSame(pipelines.get(0), pipelines.get(1), "another layout and topology, another pipeline");

			// the push constants: the light matrix of the cascade as the receivers have it, depth in [-1, 1], then the transformation
			final ApiCaster api = (ApiCaster) scene[1];
			final List<byte[]> pushes = frame.pushes();
			assertEquals(2 * cascades, pushes.size());
			for (int cascade = 0; cascade < cascades; cascade++) {
				final Matrix4f receivers = shadow.getLightSpaceMatrix(cascade);
				assertNotEquals(ClipSpace.zeroToOne(receivers), receivers, "a conversion to [0, 1] on the CPU would show in the bytes");
				final ShaderProgramRefs refs = new ShaderProgramRefs(pipelines.get(2 * cascade).state());
				assertArrayEquals(refs.expected(receivers, new Transform3D(new Vector3f(1.0f, 2.0f, 3.0f)).getOpenGLMatrix()),
						pushes.get(2 * cascade), "the entity: the light matrix in [-1, 1], its place");
				assertArrayEquals(refs.expected(receivers, api.transform),
						pushes.get(2 * cascade + 1), "the caster: the light matrix in [-1, 1], its transformation");
				// the offsets, with bytes written by hand (little endian floats): the transformation is the second matrix, at 64,
				// column after column; the translation (-4, 0.5, 7) is the fourth column, floats 12 to 14 of it, and its w is 1
				final byte[] caster = pushes.get(2 * cascade + 1);
				assertEquals(128, caster.length);
				assertArrayEquals(new byte[] { 0, 0, (byte) 0x80, (byte) 0xC0, 0, 0, 0, 0x3F, 0, 0, (byte) 0xE0, 0x40, 0, 0, (byte) 0x80, 0x3F },
						java.util.Arrays.copyOfRange(caster, 64 + 48, 64 + 64), "the translation of the transformation, at byte 112");
				assertArrayEquals(new byte[] { 0, 0, (byte) 0x80, 0x3F }, java.util.Arrays.copyOfRange(caster, 64, 68), "its first diagonal term, at byte 64");
				assertArrayEquals(new byte[] { 0, 0, (byte) 0x80, 0x3F }, java.util.Arrays.copyOfRange(caster, 60, 64), "the w of the light matrix, an orthographic one, ends the first matrix");
			}
			shadow.release();
		});
		assertNull(failure, () -> "the checks failed: " + failure);
		assertTrue(checked[0], "the checks ran");
	}

	/** What a scene of the tests holds: an entity with an indexed triangle, a caster of the render API, a caster of the facade. */
	private record Scene(Environement env, ApiCaster api) {
	}

	/** A device that refuses what {@code refuse} says (a call of a method with its arguments) and does the rest on {@code device}. */
	private static RenderDevice refusing(final NullDevice device, final BiPredicate<String, Object[]> refuse) {
		return (RenderDevice) Proxy.newProxyInstance(RenderDevice.class.getClassLoader(), new Class<?>[] { RenderDevice.class },
				(proxy, method, args) -> {
					if (refuse.test(method.getName(), args)) {
						throw new IllegalStateException("refused by the test: " + method.getName());
					}
					try {
						return method.invoke(device, args);
					} catch (final InvocationTargetException e) {
						throw e.getCause();
					}
				});
	}

	private static Scene makeScene(final NullDevice device, final List<String> log) {
		final Environement env = new Environement();
		env.getCelestialSystem().addBody(new CelestialBody(CelestialBodyType.SUN, 0.0f, 0.3f, 1.0f, Color.WHITE, 1.0f, true));
		env.getCelestialSystem().update(0L);
		final Entity entity = new Entity(env);
		entity.addComponent(new ComponentPosition(new Transform3D(new Vector3f(1.0f, 2.0f, 3.0f))));
		entity.addComponent(new ComponentStaticMesh(ResourceStaticColoredMesh.create(new float[] { 0, 0, 0, 1, 0, 0, 0, 1, 0 },
				new float[] { 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1 }, null, new int[] { 0, 1, 2 }, Topology.TRIANGLES)));
		env.addEntity(entity);
		final GpuBuffer positions = device.createBuffer(new BufferDesc("caster", 128, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.DYNAMIC), null);
		final ApiCaster api = new ApiCaster(positions, log);
		env.getEngineShadow().addShadowCaster(api);
		env.getEngineShadow().addShadowCaster(() -> log.add("facade"));
		env.passes();
		return new Scene(env, api);
	}

	/** The device refuses the pipeline of one layout and topology: only its casters are skipped, once reported, the others draw. */
	@Test
	void aPipelineTheDeviceRefusesSkipsItsCastersAndNoOtherOne() {
		final boolean[] checked = { false };
		final Scene[] scene = { null };
		final List<String> log = new ArrayList<>();
		final int[] attempts = { 0 };
		final Throwable failure = runHeadless(context -> {
			if (checked[0]) {
				return;
			}
			final NullDevice device = (NullDevice) context.getRenderDevice();
			if (scene[0] == null) {
				scene[0] = makeScene(device, log);
				return;
			}
			if (context.getFrame().index() < 2) {
				return;
			}
			checked[0] = true;
			final RenderDevice refusing = refusing(device, (name, args) -> {
				if (name.equals("pipeline") && ((PipelineState) args[0]).topology() == Topology.LINES) {
					attempts[0]++;
					return true;
				}
				return false;
			});
			final EngineShadow shadow = scene[0].env().getEngineShadow();
			final int cascades = shadow.getCascadeCount();
			final RecordingFrame frame = new RecordingFrame(context.getFrame(), log);
			log.clear();
			shadow.renderMaps(new Camera(), refusing, frame);
			final List<String> expected = new ArrayList<>();
			for (int i = 0; i < cascades; i++) {
				expected.addAll(List.of("pipeline TRIANGLES [0]", "push", "drawIndexed 3", "facade"));
			}
			assertEquals(expected, log, "the entity and the facade draw, the caster whose pipeline failed does not");
			assertEquals(1, shadow.getActiveShadowCasterCount(), "the maps are drawn: a caster is missing, not a map");
			assertEquals(1, attempts[0], "the refusal is remembered for the layout and topology, not tried again by the other cascades");
			log.clear();
			shadow.renderMaps(new Camera(), refusing, frame);
			assertEquals(expected, log, "the same in the next frame");
			assertEquals(1, attempts[0], "and the pipeline is not asked for again");
			shadow.release();
		});
		assertNull(failure, () -> "the checks failed: " + failure);
		assertTrue(checked[0], "the checks ran");
	}

	/** The depth program cannot be loaded (a build without the native shaders): the casters of the facade still draw, nothing of the API. */
	@Test
	void whenTheDepthProgramCannotBeLoadedTheCastersOfTheFacadeStillDraw() {
		final boolean[] checked = { false };
		final Scene[] scene = { null };
		final List<String> log = new ArrayList<>();
		final Throwable failure = runHeadless(context -> {
			if (checked[0]) {
				return;
			}
			final NullDevice device = (NullDevice) context.getRenderDevice();
			if (scene[0] == null) {
				scene[0] = makeScene(device, log);
				return;
			}
			if (context.getFrame().index() < 2) {
				return;
			}
			checked[0] = true;
			final int[] loads = { 0 };
			final RenderDevice refusing = refusing(device, (name, args) -> {
				if (name.equals("loadProgram")) {
					loads[0]++;
					return true;
				}
				return false;
			});
			final EngineShadow shadow = scene[0].env().getEngineShadow();
			final int cascades = shadow.getCascadeCount();
			final RecordingFrame frame = new RecordingFrame(context.getFrame(), log);
			final long pipelinesBefore = device.pipelineCount();
			log.clear();
			shadow.renderMaps(new Camera(), refusing, frame);
			final List<String> expected = new ArrayList<>();
			for (int i = 0; i < cascades; i++) {
				expected.add("facade");
			}
			assertEquals(expected, log, "no draw of the render API, the caster of the facade is drawn in every cascade");
			assertEquals(pipelinesBefore, device.pipelineCount(), "no pipeline without a program");
			assertEquals(1, shadow.getActiveShadowCasterCount(), "the maps are drawn");
			assertEquals(1, loads[0], "the failure is remembered for the device, the program is not loaded again by each cascade");
			shadow.release();
		});
		assertNull(failure, () -> "the checks failed: " + failure);
		assertTrue(checked[0], "the checks ran");
	}

	/**
	 * A caster of the facade is registered: the state of the facade is captured before the cascades and given back after them
	 * (the casters turn the depth test on for their draws, the callers of the facade find it as they left it).
	 */
	@Test
	void theStateOfTheFacadeIsCapturedAndRestoredWhenACasterDrawsThroughIt() {
		final boolean[] checked = { false };
		final Scene[] scene = { null };
		final List<String> log = new ArrayList<>();
		final List<Boolean> depthInside = new ArrayList<>();
		final Throwable failure = runHeadless(context -> {
			if (checked[0]) {
				return;
			}
			final NullDevice device = (NullDevice) context.getRenderDevice();
			if (scene[0] == null) {
				scene[0] = makeScene(device, log);
				scene[0].env().getEngineShadow().addShadowCaster(() -> depthInside.add(OpenGL.isEnabled(Flag.flag_depthTest)));
				return;
			}
			if (context.getFrame().index() < 2) {
				return;
			}
			checked[0] = true;
			final EngineShadow shadow = scene[0].env().getEngineShadow();
			final RecordingFrame frame = new RecordingFrame(context.getFrame(), log);
			OpenGL.disable(Flag.flag_depthTest);
			shadow.renderMaps(new Camera(), device, frame);
			assertEquals(shadow.getCascadeCount(), depthInside.size(), "the caster of the facade drew in every cascade");
			assertFalse(depthInside.contains(false), "the maps draw the casters of the facade with the depth test on");
			assertFalse(OpenGL.isEnabled(Flag.flag_depthTest), "the depth test is back as the caller left it");
			OpenGL.enable(Flag.flag_depthTest);
			shadow.renderMaps(new Camera(), device, frame);
			assertTrue(OpenGL.isEnabled(Flag.flag_depthTest), "and as the caller left it when it was on");
			OpenGL.disable(Flag.flag_depthTest);
			shadow.release();
		});
		assertNull(failure, () -> "the checks failed: " + failure);
		assertTrue(checked[0], "the checks ran");
	}

	/**
	 * Nothing draws through the facade (the casters and the meshes are drawn by the render API): its state is not captured, so
	 * not given back either, which would hand the state of every pass back to it for nothing.
	 */
	@Test
	void theStateOfTheFacadeIsNotCapturedWhenOnlyTheRenderApiDraws() {
		final boolean[] checked = { false };
		final Environement[] scene = { null };
		final Throwable failure = runHeadless(context -> {
			if (checked[0]) {
				return;
			}
			final NullDevice device = (NullDevice) context.getRenderDevice();
			if (scene[0] == null) {
				final Environement env = new Environement();
				env.getCelestialSystem().addBody(new CelestialBody(CelestialBodyType.SUN, 0.0f, 0.3f, 1.0f, Color.WHITE, 1.0f, true));
				env.getCelestialSystem().update(0L);
				// a caster of the render API that, as a caller of the facade would, leaves the depth test on: a capture would undo it
				env.getEngineShadow().addShadowCaster(new ShadowCaster() {
					@Override
					public boolean drawsThroughRenderApi() {
						return true;
					}

					@Override
					public void renderShadowDepth() {
					}

					@Override
					public void renderShadowDepth(final ShadowDepthDraw draw) {
						OpenGL.enable(Flag.flag_depthTest);
					}
				});
				env.passes();
				scene[0] = env;
				return;
			}
			if (context.getFrame().index() < 2) {
				return;
			}
			checked[0] = true;
			final EngineShadow shadow = scene[0].getEngineShadow();
			final RecordingFrame frame = new RecordingFrame(context.getFrame());
			OpenGL.disable(Flag.flag_depthTest);
			shadow.renderMaps(new Camera(), device, frame);
			assertEquals(1, shadow.getActiveShadowCasterCount(), "the maps are drawn");
			assertTrue(OpenGL.isEnabled(Flag.flag_depthTest), "what the casters left in the facade is left: nothing was captured to give back");
			OpenGL.disable(Flag.flag_depthTest);
			shadow.release();
		});
		assertNull(failure, () -> "the checks failed: " + failure);
		assertTrue(checked[0], "the checks ran");
	}

	/** release() gives back the maps of the pool and the depth program, and nothing is drawn afterwards. */
	@Test
	void releaseGivesBackTheTargetsAndTheDrawer() {
		final boolean[] checked = { false };
		final Scene[] scene = { null };
		final List<String> log = new ArrayList<>();
		final Throwable failure = runHeadless(context -> {
			if (checked[0]) {
				return;
			}
			final NullDevice device = (NullDevice) context.getRenderDevice();
			if (scene[0] == null) {
				scene[0] = makeScene(device, log);
				return;
			}
			if (context.getFrame().index() < 2) {
				return;
			}
			checked[0] = true;
			final Environement env = scene[0].env();
			final EngineShadow shadow = env.getEngineShadow();
			final int cascades = shadow.getCascadeCount();
			final RecordingFrame frame = new RecordingFrame(context.getFrame(), log);
			shadow.renderMaps(new Camera(), device, frame);
			assertEquals(cascades, env.currentPasses().pool().size(), "a target of the pool per cascade");
			final List<GpuTexture> maps = new ArrayList<>();
			for (int i = 0; i < cascades; i++) {
				maps.add(shadow.getCascade(0, i).getResources().getDepthTexture());
			}
			final ShaderProgram program = frame.pipelines().get(0).state().program();
			assertFalse(program.isDestroyed(), "the depth program is alive while the engine draws");

			shadow.release();
			assertEquals(0, env.currentPasses().pool().size(), "the targets of the maps left the pool");
			for (final GpuTexture map : maps) {
				assertTrue(map.isDestroyed(), "the map is given back");
			}
			assertTrue(program.isDestroyed(), "the depth program is given back with the drawer");
			final long passes = device.passCount();
			shadow.renderMaps(new Camera(), device, frame);
			assertEquals(passes, device.passCount(), "a released engine draws no pass");
			assertEquals(0, shadow.getActiveShadowCasterCount());
		});
		assertNull(failure, () -> "the checks failed: " + failure);
		assertTrue(checked[0], "the checks ran");
	}

	/** A new resolution is a new generation of the target in the pool: the receivers and the cascades know the texture changed. */
	@Test
	void aResizeGivesTheTargetsANewGeneration() {
		final boolean[] checked = { false };
		final Throwable failure = runHeadless(context -> {
			if (checked[0]) {
				return;
			}
			checked[0] = true;
			final NullDevice device = (NullDevice) context.getRenderDevice();
			final Environement env = new Environement();
			env.getCelestialSystem().addBody(new CelestialBody(CelestialBodyType.SUN, 0.0f, 0.3f, 1.0f, Color.WHITE, 1.0f, true));
			env.getCelestialSystem().update(0L);
			env.passes();
			final EngineShadow shadow = env.getEngineShadow();
			final RecordingFrame frame = new RecordingFrame(context.getFrame());
			final String name = EngineShadow.targetName(0, 0);
			shadow.renderMaps(new Camera(), device, frame);
			final long first = env.currentPasses().pool().generation(name, null);
			assertTrue(first > 0, "a made target has a generation");
			shadow.renderMaps(new Camera(), device, frame);
			assertEquals(first, env.currentPasses().pool().generation(name, null), "the same size keeps the generation");
			shadow.setShadowMapResolution(shadow.getShadowMapResolution() / 2);
			shadow.renderMaps(new Camera(), device, frame);
			assertNotEquals(first, env.currentPasses().pool().generation(name, null), "a new size is a new texture, so a new generation");
			shadow.release();
		});
		assertNull(failure, () -> "the checks failed: " + failure);
		assertTrue(checked[0], "the checks ran");
	}

	/** A caster of the render API with a layout of its own (an interleaved position and colour), drawn as lines. */
	private static final class ApiCaster implements ShadowCaster {
		private static final VertexLayout INTERLEAVED = new VertexLayout(List.of(new VertexBinding(0, 28, false)),
				List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0), new VertexAttribute(3, 0, VertexFormat.FLOAT4, 12)));
		final Matrix4f transform = new Transform3D(new Vector3f(-4.0f, 0.5f, 7.0f)).getOpenGLMatrix();
		private final GpuBuffer buffer;
		private final List<String> log;

		ApiCaster(final GpuBuffer buffer, final List<String> log) {
			this.buffer = buffer;
			this.log = log;
		}

		@Override
		public boolean drawsThroughRenderApi() {
			return true;
		}

		@Override
		public void renderShadowDepth() {
			this.log.add("the facade contract of a caster of the render API is never called");
		}

		@Override
		public void renderShadowDepth(final ShadowDepthDraw draw) {
			draw.draw(this.transform, ApiCaster.INTERLEAVED, List.of(this.buffer), null, IndexType.UINT32, 4, Topology.LINES);
		}
	}

	/** The names of the push constants of a program, to write what a draw should have pushed. */
	private record ShaderProgramRefs(PipelineState state) {
		/** The bytes the push constants hold for these two matrices. */
		byte[] expected(final Matrix4f lightSpace, final Matrix4f transformation) {
			final UniformData data = UniformData.forPushConstants(this.state.program().reflection().pushConstants());
			final UniformRef light = this.state.program().uniform("in_lightSpaceMatrix");
			final UniformRef transform = this.state.program().uniform("in_matrixTransformation");
			data.set(light, lightSpace);
			data.set(transform, transformation);
			return data.data().toArray(ValueLayout.JAVA_BYTE);
		}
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
		private final List<Pipeline> pipelines = new ArrayList<>();
		private final List<byte[]> pushes = new ArrayList<>();
		/** What the passes record, in order: the pipelines set, the pushes, the draws; null to keep none. */
		private final List<String> log;

		RecordingFrame(final Frame frame) {
			this(frame, null);
		}

		RecordingFrame(final Frame frame, final List<String> log) {
			this.frame = frame;
			this.log = log;
		}

		List<RenderPassDesc> passes() {
			return this.passes;
		}

		/** The pipelines set by the passes, in order. */
		List<Pipeline> pipelines() {
			return this.pipelines;
		}

		/** The push constants as each draw had them, in order. */
		List<byte[]> pushes() {
			return this.pushes;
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
				public RenderPassEncoder openPass() {
					return encoder.openPass();
				}

				@Override
				public RenderPassEncoder beginPass(final RenderPassDesc desc) {
					RecordingFrame.this.passes.add(desc);
					return RecordingFrame.this.log == null ? encoder.beginPass(desc) : new RecordingPass(encoder.beginPass(desc));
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

		/** A pass whose pipelines, push constants and draws are noted, and forwarded. */
		private final class RecordingPass implements RenderPassEncoder {
			private final RenderPassEncoder pass;

			RecordingPass(final RenderPassEncoder pass) {
				this.pass = pass;
			}

			@Override
			public void setPipeline(final Pipeline pipeline) {
				RecordingFrame.this.pipelines.add(pipeline);
				RecordingFrame.this.log.add("pipeline " + pipeline.state().topology() + " "
						+ pipeline.state().vertexLayout().bindings().stream().map(binding -> Integer.toString(binding.binding())).toList());
				this.pass.setPipeline(pipeline);
			}

			@Override
			public void pushConstants(final UniformData values) {
				RecordingFrame.this.pushes.add(values.data().toArray(ValueLayout.JAVA_BYTE));
				RecordingFrame.this.log.add("push");
				this.pass.pushConstants(values);
			}

			@Override
			public void draw(final int vertexCount, final int firstVertex) {
				RecordingFrame.this.log.add("draw " + vertexCount);
				this.pass.draw(vertexCount, firstVertex);
			}

			@Override
			public void drawIndexed(final int indexCount, final int firstIndex, final int baseVertex) {
				RecordingFrame.this.log.add("drawIndexed " + indexCount);
				this.pass.drawIndexed(indexCount, firstIndex, baseVertex);
			}

			@Override
			public void setVertexBuffer(final int binding, final GpuBuffer buffer, final long offset) {
				this.pass.setVertexBuffer(binding, buffer, offset);
			}

			@Override
			public void setVertexBuffer(final int binding, final TransientSlice slice) {
				this.pass.setVertexBuffer(binding, slice);
			}

			@Override
			public void setIndexBuffer(final GpuBuffer buffer, final long offset, final IndexType type) {
				this.pass.setIndexBuffer(buffer, offset, type);
			}

			@Override
			public void setIndexBuffer(final TransientSlice slice, final IndexType type) {
				this.pass.setIndexBuffer(slice, type);
			}

			@Override
			public void bindSet(final int set, final org.atriasoft.gale.render.ResourceSet resources) {
				this.pass.bindSet(set, resources);
			}

			@Override
			public void bindSet(final int set, final org.atriasoft.gale.render.ResourceSet resources, final UniformData ringBlock) {
				this.pass.bindSet(set, resources, ringBlock);
			}

			@Override
			public void setDrawUniforms(final UniformData block) {
				this.pass.setDrawUniforms(block);
			}

			@Override
			public void setViewport(final PixelRect rect) {
				this.pass.setViewport(rect);
			}

			@Override
			public void setScissor(final PixelRect rect) {
				this.pass.setScissor(rect);
			}

			@Override
			public void setBlendConstant(final float r, final float g, final float b, final float a) {
				this.pass.setBlendConstant(r, g, b, a);
			}

			@Override
			public void clearColor(final PixelRect rect, final int attachment, final Color color) {
				this.pass.clearColor(rect, attachment, color);
			}

			@Override
			public void clearDepth(final PixelRect rect, final float depth) {
				this.pass.clearDepth(rect, depth);
			}

			@Override
			public void close() {
				this.pass.close();
			}
		}

		@Override
		public void close() {
			this.frame.close();
		}
	}
}
