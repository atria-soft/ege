package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.ValueLayout;
import java.lang.reflect.Field;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

import org.atriasoft.ege.Ege;
import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.components.ComponentMesh;
import org.atriasoft.ege.components.ComponentPosition;
import org.atriasoft.ege.components.ComponentRenderMeshWireframe;
import org.atriasoft.ege.components.part.RenderContext;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Transform3D;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.backend3d.FacadeMode;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.WindowContext;
import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.UniformRef;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.VertexInput;
import org.atriasoft.gale.render.nil.NullBackendProvider;
import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.gale.window.headless.HeadlessWindow;
import org.atriasoft.loader3d.resources.ResourceMeshHeightMap;
import org.atriasoft.loader3d.resources.ResourceStaticColoredMesh;
import org.atriasoft.loader3d.resources.ResourceStaticMesh;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * {@link ComponentRenderMeshWireframe} where the facade cannot run (Vulkan, lot R4.3h): it takes the projection and the camera
 * of the view its context gives it ({@link RenderContext#getSceneView()}), never the facade's stack (which throws there), and
 * a view it cannot draw (no pass, no projection) is said once per cause, not once per frame. A headless gale on the null device,
 * {@link FacadeMode} set to Vulkan around the draws.
 */
class WireframeComponentVulkanTest {
	private static final Uri VERTEX = new Uri("DATA", "wireframeComponentTest.vert");
	private static final Uri FRAGMENT = new Uri("DATA", "wireframeComponentTest.frag");
	/** Frames drawn: the mesh sends its buffers in the first. */
	private static final int FRAMES = 4;

	/** What the legacy program reads: the position, the matrices and the lights in the Draw block (as the wireframe of the editors). */
	private static ProgramReflection program() {
		final BlockLayout light = BlockLayout.builder("Light").add("color", UniformType.VEC3).add("position", UniformType.VEC3)
				.add("attenuation", UniformType.VEC3).buildStruct();
		final BlockLayout draw = BlockLayout.builder("DrawUniforms").add("in_matrixTransformation", UniformType.MAT4)
				.add("in_matrixProjection", UniformType.MAT4).add("in_matrixView", UniformType.MAT4).addStruct("in_lights", light, 8).build();
		return new ProgramReflection(ShaderDialect.LEGACY, List.of(new VertexInput("in_position", 0, UniformType.VEC3)),
				List.of(new SetLayout(2, List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, draw, 16)))), null);
	}

	/** A component with a mesh made of a triangle, and its position: what the wireframe draws. */
	private static ComponentMesh triangle() {
		final ResourceStaticMesh mesh = ResourceStaticColoredMesh.create(new float[] { 0, 0, 0, 1, 0, 0, 0, 1, 0 },
				new float[] { 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1 }, null, new int[] { 0, 1, 2 }, Topology.TRIANGLES);
		return new ComponentMesh((ResourceMeshHeightMap) null) {
			@Override
			public ResourceStaticMesh getMesh() {
				return mesh;
			}
		};
	}

	private static ComponentRenderMeshWireframe wireframe(final ComponentMesh mesh, final ComponentPosition position) {
		final ComponentRenderMeshWireframe component = new ComponentRenderMeshWireframe(new WireframeRenderer(VERTEX, FRAGMENT, false));
		component.addFriendComponent(mesh);
		component.addFriendComponent(position);
		return component;
	}

	private static void resetWarnings() throws ReflectiveOperationException {
		for (final String name : List.of("warnedNoView", "warnedNoProjection")) {
			final Field flag = ComponentRenderMeshWireframe.class.getDeclaredField(name);
			flag.setAccessible(true);
			flag.setBoolean(null, false);
		}
	}

	/** The 16 floats a mat4 of the Draw block holds after the last draw of {@code renderer}. */
	private static float[] written(final WireframeRenderer renderer, final String name) {
		final UniformData data = renderer.lastDrawData();
		final UniformRef ref = renderer.lastPipeline().state().program().uniform(name);
		final float[] values = new float[16];
		for (int i = 0; i < 16; i++) {
			values[i] = data.data().get(ValueLayout.JAVA_FLOAT_UNALIGNED, ref.offset() + 4L * i);
		}
		return values;
	}

	@Test
	void whereTheFacadeCannotRunTheMatricesAreThoseOfTheViewOfTheContext() throws ReflectiveOperationException {
		WireframeComponentVulkanTest.resetWarnings();
		final int[] checked = { 0 };
		final ComponentPosition position = new ComponentPosition(new Transform3D(new Vector3f(1.0f, 2.0f, 3.0f)));
		final ComponentRenderMeshWireframe[] made = { null };
		final Throwable failure = WireframeComponentVulkanTest.runHeadless(context -> {
			final NullDevice device = (NullDevice) context.getRenderDevice();
			if (made[0] == null) {
				// the buffers of the mesh are sent by the update of the resources between the frames: drawn from the next frame
				device.registerProgram(VERTEX, FRAGMENT, WireframeComponentVulkanTest.program());
				made[0] = WireframeComponentVulkanTest.wireframe(WireframeComponentVulkanTest.triangle(), position);
				return;
			}
			final ComponentRenderMeshWireframe component = made[0];
			final Camera first = new Camera();
			first.setPosition(new Vector3f(4, 5, 6));
			first.setPitch(0.3f);
			final Camera second = new Camera();
			second.setPosition(new Vector3f(-7, 8, 9));
			second.setPitch(-0.2f);
			final PixelRect rect = new PixelRect(0, 0, 64, 64);
			final Matrix4f projection = Matrix4f.createMatrixPerspective(1.2f, 1.5f, 0.5f, 400f);
			final Matrix4f other = Matrix4f.createMatrixPerspective(0.7f, 1.0f, 1.0f, 90f);
			final RenderContext render = new RenderContext(null, null);
			final RenderApi before = FacadeMode.set(RenderApi.VULKAN);
			try (ViewPass pass = ViewPass.open(device, context.getFrame(), rect)) {
				render.setViewPass(pass);
				final long drawsBefore = device.drawCalls();
				render.setSceneView(new SceneView("main", first, projection, rect));
				component.render(render);
				assertEquals(1L, device.drawCalls() - drawsBefore, "the mesh is drawn into the pass of the view");
				final WireframeRenderer renderer = WireframeComponentVulkanTest.rendererOf(component);
				assertArrayEquals(ClipSpace.zeroToOne(projection).asArrayTransposed(), WireframeComponentVulkanTest.written(renderer, "in_matrixProjection"),
						"the projection of the view, in [0, 1]");
				assertArrayEquals(first.getConvertionMatrix().asArrayTransposed(), WireframeComponentVulkanTest.written(renderer, "in_matrixView"),
						"the camera of the view");
				assertArrayEquals(position.getTransform().getOpenGLMatrix().asArrayTransposed(),
						WireframeComponentVulkanTest.written(renderer, "in_matrixTransformation"), "the place of the entity");
				// another view next: its own projection and camera, nothing kept of the first
				render.setSceneView(new SceneView("inset", second, other, rect));
				component.render(render);
				assertArrayEquals(ClipSpace.zeroToOne(other).asArrayTransposed(), WireframeComponentVulkanTest.written(renderer, "in_matrixProjection"));
				assertArrayEquals(second.getConvertionMatrix().asArrayTransposed(), WireframeComponentVulkanTest.written(renderer, "in_matrixView"));
				assertFalse(Arrays.equals(first.getConvertionMatrix().asArrayTransposed(), WireframeComponentVulkanTest.written(renderer, "in_matrixView")));
				assertEquals(2L, device.drawCalls() - drawsBefore, "one draw for each view");
				checked[0]++;
			} finally {
				FacadeMode.set(before);
			}
		});
		assertNull(failure, () -> String.valueOf(failure));
		assertTrue(checked[0] >= 1, "the mesh was drawn in some frame: " + checked[0]);
	}

	@Test
	void aViewItCannotDrawIsSaidOncePerCauseNotOncePerFrame() throws ReflectiveOperationException {
		WireframeComponentVulkanTest.resetWarnings();
		final Logger logger = (Logger) LoggerFactory.getLogger(ComponentRenderMeshWireframe.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		final int[] frames = { 0 };
		final ComponentRenderMeshWireframe[] made = { null };
		final Throwable failure;
		try {
			failure = WireframeComponentVulkanTest.runHeadless(context -> {
				final NullDevice device = (NullDevice) context.getRenderDevice();
				if (made[0] == null) {
					device.registerProgram(VERTEX, FRAGMENT, WireframeComponentVulkanTest.program());
					made[0] = WireframeComponentVulkanTest.wireframe(WireframeComponentVulkanTest.triangle(),
							new ComponentPosition(new Transform3D(new Vector3f(0, 0, 0))));
				}
				final ComponentRenderMeshWireframe component = made[0];
				final PixelRect rect = new PixelRect(0, 0, 64, 64);
				final RenderContext render = new RenderContext(null, null);
				final long drawsBefore = device.drawCalls();
				final RenderApi before = FacadeMode.set(RenderApi.VULKAN);
				try (ViewPass pass = ViewPass.open(device, context.getFrame(), rect)) {
					// a view that opened no pass (Environement.render without a ViewPass)
					render.setViewPass(null);
					render.setSceneView(new SceneView("main", new Camera(), Matrix4f.createMatrixPerspective(1.2f, 1.5f, 0.5f, 400f), rect));
					component.render(render);
					// a pass, and a view without a projection: the legacy overload where the facade cannot give one
					render.setViewPass(pass);
					render.setSceneView(SceneView.fromFacade("legacy", new Camera()));
					assertNull(render.getSceneView().projection(), "nothing to draw with");
					component.render(render);
					// and no view at all
					render.setSceneView(null);
					component.render(render);
				} finally {
					FacadeMode.set(before);
				}
				assertEquals(0L, device.drawCalls() - drawsBefore, "nothing is drawn without a pass or a projection");
				frames[0]++;
			});
		} finally {
			logger.detachAppender(appender);
		}
		assertNull(failure, () -> String.valueOf(failure));
		assertTrue(frames[0] >= 2, "several frames ran: " + frames[0]);
		final List<ILoggingEvent> warnings = appender.list.stream().filter(event -> event.getLevel() == Level.WARN).toList();
		assertEquals(2, warnings.size(), () -> "one warning for each of the two causes, over " + frames[0] + " frames: " + warnings);
		assertNotNull(warnings.stream().filter(event -> event.getFormattedMessage().contains("without a pass")).findFirst().orElse(null));
		assertNotNull(warnings.stream().filter(event -> event.getFormattedMessage().contains("without a projection")).findFirst().orElse(null));
	}

	/** The renderer of the component, which it does not give. */
	private static WireframeRenderer rendererOf(final ComponentRenderMeshWireframe component) {
		try {
			final Field field = ComponentRenderMeshWireframe.class.getDeclaredField("renderer");
			field.setAccessible(true);
			return (WireframeRenderer) field.get(component);
		} catch (final ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	/** A headless gale on the null device: {@code check} runs in each frame, {@link #FRAMES} of them. */
	private static Throwable runHeadless(final Consumer<GaleContext> check) {
		final GaleContext before = GaleContext.getContext();
		final String name = Thread.currentThread().getName();
		final Throwable[] failure = { null };
		final GaleApplication application = new GaleApplication() {
			@Override
			public void onDraw(final GaleContext context) {
				try {
					check.accept(context);
				} catch (final RuntimeException | Error ex) {
					failure[0] = ex;
					context.stop(-1);
					return;
				}
				if (context.getFrame().index() >= WireframeComponentVulkanTest.FRAMES) {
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
}
