package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;

import org.atriasoft.ege.Light;
import org.atriasoft.ege.Material;
import org.atriasoft.ege.camera.Camera;
import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.backend3d.CompareFunc;
import org.atriasoft.gale.backend3d.FacadeMode;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.backend3d.OpenGL.Flag;
import org.atriasoft.gale.backend3d.PolygonMode;
import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.DepthBias;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.IndexType;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.UniformRef;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.VertexInput;
import org.atriasoft.gale.render.VertexLayout;
import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.gale.render.shader.ViewScene;
import org.atriasoft.loader3d.resources.MeshDraw;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

/**
 * The drawer of ege's render components on the null device (lot R4.3c): one draw per request, the lights, the transform and the
 * material at the offsets of the reflection, the set 1 made again when a texture changes, the pipeline state of the facade's
 * draws, and the fallback to the facade (one warning) for a program that does not load or that ege does not serve.
 */
class MeshDrawerTest {
	private static final ValueLayout.OfFloat FLOAT = ValueLayout.JAVA_FLOAT_UNALIGNED;
	static final Uri VERTEX = new Uri("DATA", "meshDrawerTest.vert");
	static final Uri FRAGMENT = new Uri("DATA", "meshDrawerTest.frag");
	private static final int VERTICES = 6;

	private static BlockLayout lightStruct() {
		return BlockLayout.builder("Light").add("color", UniformType.VEC3).add("position", UniformType.VEC3)
				.add("attenuation", UniformType.VEC3).add("direction", UniformType.VEC3).add("cutoffCos", UniformType.FLOAT)
				.add("cutoffCosInner", UniformType.FLOAT).add("radius", UniformType.FLOAT).add("range", UniformType.FLOAT).buildStruct();
	}

	/** What the build says of a lit textured native program of ege: view, material, lights, the transform pushed. */
	static ProgramReflection litProgram(final String sampler) {
		final BlockLayout factors = BlockLayout.builder("MaterialFactors").add("ambientFactor", UniformType.VEC3)
				.add("diffuseFactor", UniformType.VEC3).add("specularFactor", UniformType.VEC3).add("shininess", UniformType.FLOAT).buildStruct();
		final BlockLayout material = BlockLayout.builder("Material").addStruct("in_material", factors, 0).build();
		final BlockLayout draw = BlockLayout.builder("Draw").addStruct("in_lights", MeshDrawerTest.lightStruct(), 8).build();
		final BlockLayout push = BlockLayout.builder("Push").add("in_matrixTransformation", UniformType.MAT4).build();
		return new ProgramReflection(ShaderDialect.NATIVE,
				List.of(new VertexInput("in_position", 0, UniformType.VEC3), new VertexInput("in_textureCoords", 1, UniformType.VEC2),
						new VertexInput("in_normal", 2, UniformType.VEC3)),
				List.of(ViewScene.set0(),
						new SetLayout(1, List.of(BindingLayout.textures(0, sampler, 1, TextureKind.TEXTURE_2D, false, 0),
								BindingLayout.block(1, BindingKind.BUFFER_BLOCK, material, 1))),
						new SetLayout(2, List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, draw, 2)))),
				push);
	}

	static NullDevice device(final ProgramReflection program) {
		final NullDevice device = new NullDevice();
		if (program != null) {
			device.registerProgram(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT, program);
		}
		return device;
	}

	static MeshDraw mesh(final NullDevice device, final boolean indexed) {
		final List<GpuBuffer> streams = new ArrayList<>(Arrays.asList(new GpuBuffer[4]));
		streams.set(0, device.createBuffer(new BufferDesc("positions", MeshDrawerTest.VERTICES * 12L, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC),
				MemorySegment.ofArray(new float[MeshDrawerTest.VERTICES * 3])));
		streams.set(1, device.createBuffer(new BufferDesc("uv", MeshDrawerTest.VERTICES * 8L, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC),
				MemorySegment.ofArray(new float[MeshDrawerTest.VERTICES * 2])));
		streams.set(2, device.createBuffer(new BufferDesc("normals", MeshDrawerTest.VERTICES * 12L, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC),
				MemorySegment.ofArray(new float[MeshDrawerTest.VERTICES * 3])));
		GpuBuffer indices = null;
		if (indexed) {
			indices = device.createBuffer(new BufferDesc("indices", MeshDrawerTest.VERTICES * 4L, EnumSet.of(BufferUsage.INDEX), BufferUpdate.STATIC),
					MemorySegment.ofArray(new int[] { 0, 1, 2, 3, 4, 5 }));
		}
		return new MeshDraw(VertexLayout.SEPARATE_STREAMS, streams, indices, IndexType.UINT32, MeshDrawerTest.VERTICES, Topology.TRIANGLES, null);
	}

	static GpuTexture texture(final NullDevice device, final String name) {
		return device.createTexture(new TextureDesc(name, TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 4, 4, 1, 1, 1,
				EnumSet.of(TextureUsage.SAMPLED)));
	}

	private static Light sun() {
		final Light light = new Light(new Color(0.25f, 0.5f, 0.75f, 1f), new Vector3f(1, 2, 3), new Vector3f(1, 0.1f, 0.01f));
		light.setRadius(12f);
		light.setRange(90f);
		return light;
	}

	static SceneDraw scene(final NullDevice device, final Frame frame, final ViewPass pass) {
		final SceneDraw scene = new SceneDraw();
		scene.prepare(device, frame);
		scene.begin(pass, new SceneView("main", new Camera(), Matrix4f.createMatrixPerspective(1.2f, 1.5f, 0.5f, 400f), null), null);
		return scene;
	}

	private static float float32(final MeshDrawer drawer, final String name, final int component) {
		final UniformRef ref = drawer.program().uniform(name);
		assertFalse(ref.isAbsent(), name);
		final UniformData data = ref.set() == UniformRef.PUSH_CONSTANTS ? drawer.pushData() : drawer.drawData();
		return data.data().get(MeshDrawerTest.FLOAT, ref.offset() + 4L * component);
	}

	@Test
	void oneDrawPerRequestWithItsBlocksAtTheOffsetsOfTheReflection() {
		final NullDevice device = MeshDrawerTest.device(MeshDrawerTest.litProgram("in_textureBase"));
		final MeshDrawer drawer = new MeshDrawer(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT);
		final MaterialSets sets = new MaterialSets();
		sets.texture("in_textureBase", MeshDrawerTest.texture(device, "base"), SamplerDesc.LINEAR_MIPMAP_REPEAT);
		sets.material(new Material());
		final MeshDraw mesh = MeshDrawerTest.mesh(device, true);
		final Matrix4f transform = Matrix4f.createMatrixScale(7, 8, 9);
		final Light[] lights = new Light[8];
		lights[1] = MeshDrawerTest.sun();
		try (Frame frame = device.beginFrame()) {
			final SceneDraw scene;
			try (ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
				// the dummy shadow map is made outside any pass: the view of this test was opened by the same frame, after prepare
				scene = MeshDrawerTest.scene(device, frame, pass);
				assertTrue(scene.canDraw());
				for (int i = 0; i < 3; i++) {
					assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).transform(transform).lights(lights).material(sets)));
				}
				assertEquals(1, pass.passCount(), "every entity in the pass of the view");
				assertEquals(3, scene.drawCount());
			}
		}
		assertEquals(3, device.drawCalls(), "one draw per entity");
		assertEquals(3L * MeshDrawerTest.VERTICES, device.drawnVertexCount());
		assertEquals(1, device.pipelineCount(), "one pipeline for the three entities");
		assertEquals(1, drawer.pipelineCount());
		// the transform is pushed, at the offset of the reflection
		assertEquals(7f, MeshDrawerTest.float32(drawer, "in_matrixTransformation", 0));
		// the light 1 is the sun, the others have no colour and an attenuation of one
		assertEquals(0.25f, MeshDrawerTest.float32(drawer, "in_lights[1].color", 0));
		assertEquals(0.75f, MeshDrawerTest.float32(drawer, "in_lights[1].color", 2));
		assertEquals(3f, MeshDrawerTest.float32(drawer, "in_lights[1].position", 2));
		assertEquals(0.1f, MeshDrawerTest.float32(drawer, "in_lights[1].attenuation", 1));
		assertEquals(12f, MeshDrawerTest.float32(drawer, "in_lights[1].radius", 0));
		assertEquals(90f, MeshDrawerTest.float32(drawer, "in_lights[1].range", 0), "the range the request carries, 4 bytes after the radius");
		assertEquals(0f, MeshDrawerTest.float32(drawer, "in_lights[0].range", 0));
		assertEquals(0f, MeshDrawerTest.float32(drawer, "in_lights[0].color", 0));
		assertEquals(1f, MeshDrawerTest.float32(drawer, "in_lights[0].attenuation", 0));
		assertEquals(1f, MeshDrawerTest.float32(drawer, "in_lights[7].attenuation", 0));
	}

	@Test
	void theStateIsTheOneTheFacadeAppliesToTheseDraws() {
		// the state the facade draws a render component with once its flags are applied (flushFacadeFlags): the depth test the 3D
		// widget turns on and the blend it leaves off, tracked by the facade under the null backend (which calls no OpenGL)
		final RenderApi before = FacadeMode.set(RenderApi.NONE);
		final boolean blend;
		final boolean depthTest;
		final boolean cullFace;
		final CompareFunc depthFunc;
		final boolean depthMask;
		final PolygonMode polygon;
		final float offsetFactor;
		final float offsetUnits;
		try {
			OpenGL.disable(Flag.flag_blend);
			OpenGL.enable(Flag.flag_depthTest);
			OpenGL.disable(Flag.flag_cullFace);
			OpenGL.depthFunc(CompareFunc.LESS);
			OpenGL.depthMask(true);
			OpenGL.polygonMode(PolygonMode.FILL);
			OpenGL.updateAllFlags();
			blend = OpenGL.isEnabled(Flag.flag_blend);
			depthTest = OpenGL.isEnabled(Flag.flag_depthTest);
			cullFace = OpenGL.isEnabled(Flag.flag_cullFace);
			depthFunc = OpenGL.getDepthFunc();
			depthMask = OpenGL.isDepthMask();
			polygon = OpenGL.getPolygonMode();
			offsetFactor = OpenGL.getPolygonOffsetFactor();
			offsetUnits = OpenGL.getPolygonOffsetUnits();
		} finally {
			FacadeMode.set(before);
		}
		final NullDevice device = MeshDrawerTest.device(MeshDrawerTest.litProgram("in_textureBase"));
		final MeshDrawer drawer = new MeshDrawer(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT);
		final MaterialSets sets = new MaterialSets();
		sets.texture("in_textureBase", MeshDrawerTest.texture(device, "base"), SamplerDesc.LINEAR_MIPMAP_REPEAT);
		final MeshDraw mesh = MeshDrawerTest.mesh(device, false);
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			final SceneDraw scene = MeshDrawerTest.scene(device, frame, pass);
			assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).material(sets)));
			assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).material(sets).cull(CullMode.BACK)));
		}
		assertEquals(2, drawer.pipelineCount(), "one per culling");
		final PipelineState state = drawer.lastPipeline().state();
		assertEquals(CullMode.BACK, state.raster().cull());
		assertEquals(Topology.TRIANGLES, state.topology());
		// each field of the pipeline is what the facade tracked: the same function of the same state
		assertEquals(blend ? BlendState.ALPHA : BlendState.OPAQUE, state.blend(), "no blending where the facade blends nothing");
		assertTrue(depthTest && depthFunc == CompareFunc.LESS && depthMask, "the facade tests LESS and writes");
		assertEquals(DepthState.LESS_WRITE, state.depth(), "the depth test of the facade: LESS, written");
		assertFalse(cullFace, "the facade culls nothing itself: the culling is the texture's choice (MipTexture.cull)");
		assertEquals("FILL", polygon.name());
		assertEquals(polygon.name(), state.raster().polygonMode().name(), "filled, as the facade");
		assertEquals(0f, offsetFactor);
		assertEquals(0f, offsetUnits);
		assertEquals(DepthBias.NONE, state.raster().depthBias(), "no polygon offset");
		assertEquals(3, state.vertexLayout().attributes().size(), "the position, the texture coordinates and the normal the program reads");
		assertEquals(2, device.drawCalls());
		assertEquals(2L * MeshDrawerTest.VERTICES, device.drawnVertexCount(), "by vertex count when the mesh has no index");
	}

	@Test
	void theSetOfTheMaterialIsMadeAgainWhenATextureChanges() {
		final NullDevice device = MeshDrawerTest.device(MeshDrawerTest.litProgram("in_textureBase"));
		final MeshDrawer drawer = new MeshDrawer(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT);
		final MaterialSets sets = new MaterialSets();
		final GpuTexture first = MeshDrawerTest.texture(device, "first");
		final GpuTexture second = MeshDrawerTest.texture(device, "second");
		final MeshDraw mesh = MeshDrawerTest.mesh(device, false);
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			final SceneDraw scene = MeshDrawerTest.scene(device, frame, pass);
			sets.texture("in_textureBase", first, SamplerDesc.LINEAR_MIPMAP_REPEAT);
			assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).material(sets)));
			assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).material(sets)));
			assertEquals(1, sets.setBuilds(), "the same texture: the same set");
			sets.texture("in_textureBase", second, SamplerDesc.LINEAR_MIPMAP_REPEAT);
			assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).material(sets)));
			assertEquals(2, sets.setBuilds(), "another texture: the set is made again");
			// a material that changes remakes its block and so the set
			final Material other = new Material();
			other.setShininess(77f);
			sets.material(other);
			assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).material(sets)));
			assertEquals(3, sets.setBuilds());
		}
		assertEquals(4, device.drawCalls());
	}

	@Test
	void theMaterialIsWrittenInItsBlock() {
		final NullDevice device = MeshDrawerTest.device(MeshDrawerTest.litProgram("in_textureBase"));
		final MeshDrawer drawer = new MeshDrawer(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT);
		final MaterialSets sets = new MaterialSets();
		sets.texture("in_textureBase", MeshDrawerTest.texture(device, "base"), SamplerDesc.LINEAR_MIPMAP_REPEAT);
		final Material material = new Material();
		material.setShininess(33f);
		sets.material(material);
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			final SceneDraw scene = MeshDrawerTest.scene(device, frame, pass);
			assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(MeshDrawerTest.mesh(device, false), false).material(sets)));
		}
		assertEquals(33f, sets.blockValue(drawer.program(), "in_material.shininess", 0));
	}

	@Test
	void aProgramThatDoesNotLoadIsDrawnByTheFacadeWithOneWarning(@TempDir final Path folder) throws IOException {
		// a native source whose build did not run: the device refuses it
		Files.writeString(folder.resolve("unbuilt.vert"), "#version 450\nvoid main() {}\n");
		Files.writeString(folder.resolve("unbuilt.frag"), "#version 450\nvoid main() {}\n");
		final NullDevice device = MeshDrawerTest.device(null);
		final MeshDrawer drawer = new MeshDrawer(new Uri("FILE", folder.resolve("unbuilt.vert").toString()),
				new Uri("FILE", folder.resolve("unbuilt.frag").toString()));
		final MaterialSets sets = new MaterialSets();
		final MeshDraw mesh = MeshDrawerTest.mesh(device, false);
		final Logger logger = (Logger) LoggerFactory.getLogger(MeshDrawer.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			final SceneDraw scene = MeshDrawerTest.scene(device, frame, pass);
			for (int i = 0; i < 5; i++) {
				assertFalse(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).material(sets)), "the component draws through the facade");
			}
			assertFalse(pass.hasBegun(), "nothing was recorded");
		} finally {
			logger.detachAppender(appender);
		}
		assertEquals(0, device.drawCalls());
		assertNull(drawer.program());
		final long warnings = appender.list.stream().filter(event -> event.getLevel() == Level.WARN).count();
		assertEquals(1, warnings, "one warning, not one per frame");
	}

	@Test
	void aProgramWhoseUniformsEgeDoesNotWriteIsLeftToTheFacade() {
		// the lamps of dementia: a block of its own in the Draw block, sent to the facade's program by the game
		final BlockLayout draw = BlockLayout.builder("Draw").add("in_lampColor", UniformType.VEC3).build();
		final ProgramReflection foreign = new ProgramReflection(ShaderDialect.LEGACY, List.of(new VertexInput("in_position", 0, UniformType.VEC3)),
				List.of(new SetLayout(2, List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, draw, 2)))), null);
		final NullDevice device = MeshDrawerTest.device(foreign);
		final MeshDrawer drawer = new MeshDrawer(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT);
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			final SceneDraw scene = MeshDrawerTest.scene(device, frame, pass);
			assertFalse(drawer.draw(scene, new MeshDrawer.Request().mesh(MeshDrawerTest.mesh(device, false), false)));
		}
		assertEquals(0, device.drawCalls());
	}

	@Test
	void withoutThePassOfTheViewNothingIsDrawn() {
		final NullDevice device = MeshDrawerTest.device(MeshDrawerTest.litProgram("in_textureBase"));
		final MeshDrawer drawer = new MeshDrawer(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT);
		final SceneDraw scene = new SceneDraw();
		assertFalse(scene.canDraw());
		assertFalse(drawer.draw(scene, new MeshDrawer.Request().mesh(MeshDrawerTest.mesh(device, false), false)));
		assertEquals(0, device.drawCalls());
		assertSame(scene.drawer(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT), scene.drawer(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT),
				"one drawer per program, shared by the components");
	}
}
