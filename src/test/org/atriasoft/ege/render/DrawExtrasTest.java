package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.ValueLayout;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.engines.EngineRender;
import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.UniformRef;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.VertexInput;
import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.gale.render.shader.ViewScene;
import org.atriasoft.ege.components.ComponentRender;
import org.atriasoft.ege.components.part.RenderContext;
import org.atriasoft.loader3d.resources.MeshDraw;
import org.junit.jupiter.api.Test;

/**
 * What a caller writes into the Draw block of the programs it gives to ege (lot R4.4a, {@link DrawExtras}) on the null device: a
 * program that declares uniforms ege does not know is accepted when the extras name them all, refused otherwise; the values are
 * at the offsets the reflection gives; a name the program does not declare is ignored and a name the extras did not declare is
 * refused; the block is written again only when the object or its version changed.
 */
class DrawExtrasTest {
	private static final ValueLayout.OfFloat FLOAT = ValueLayout.JAVA_FLOAT_UNALIGNED;
	private static final ValueLayout.OfInt INT = ValueLayout.JAVA_INT_UNALIGNED;

	/** The "Surface light" block of dementia in little: a colour, a count and an array of structures, after the lights of ege. */
	static ProgramReflection program(final String... extraMembers) {
		final BlockLayout dynamic = BlockLayout.builder("Dynamic").add("position", UniformType.VEC3).add("power", UniformType.FLOAT).buildStruct();
		final BlockLayout light = BlockLayout.builder("Light").add("color", UniformType.VEC3).add("position", UniformType.VEC3)
				.add("attenuation", UniformType.VEC3).add("direction", UniformType.VEC3).add("cutoffCos", UniformType.FLOAT)
				.add("cutoffCosInner", UniformType.FLOAT).add("radius", UniformType.FLOAT).add("range", UniformType.FLOAT).buildStruct();
		final BlockLayout.Builder draw = BlockLayout.builder("Draw").addStruct("in_lights", light, 8).add("in_ambient", UniformType.VEC3)
				.add("in_sunCount", UniformType.INT).addStruct("in_dynamic", dynamic, 3);
		for (final String name : extraMembers) {
			draw.add(name, UniformType.FLOAT);
		}
		final BlockLayout push = BlockLayout.builder("Push").add("in_matrixTransformation", UniformType.MAT4).build();
		return new ProgramReflection(ShaderDialect.NATIVE, List.of(new VertexInput("in_position", 0, UniformType.VEC3)),
				List.of(ViewScene.set0(), new SetLayout(2, List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, draw.build(), 2)))), push);
	}

	/** A caller: counts how many times it wrote, and writes an ambient colour, a count and the second dynamic light. */
	static class Surface implements DrawExtras {
		private final Set<String> names;
		private long version = 1;
		private float ambient;
		int writes;

		Surface(final float ambient, final String... names) {
			this.ambient = ambient;
			this.names = Set.of(names);
		}

		void change(final float value) {
			this.ambient = value;
			this.version++;
		}

		@Override
		public Set<String> names() {
			return this.names;
		}

		@Override
		public long version() {
			return this.version;
		}

		@Override
		public void write(final DrawWriter writer) {
			this.writes++;
			writer.set("in_ambient", new Vector3f(this.ambient, this.ambient * 2, this.ambient * 3));
			writer.set("in_sunCount", 2);
			writer.set("in_dynamic[1].position", new Vector3f(4, 5, 6));
			writer.set("in_dynamic[1].power", 7.5f);
			// a name the program does not declare is skipped
			writer.set("in_notInTheProgram", 1f);
		}
	}

	/** A caller that writes the one uniform nobody else names. */
	private static DrawExtras lift(final float value) {
		return new DrawExtras() {
			@Override
			public Set<String> names() {
				return Set.of("in_bodyLift");
			}

			@Override
			public long version() {
				return 1;
			}

			@Override
			public void write(final DrawWriter writer) {
				writer.set("in_bodyLift", value);
			}
		};
	}

	private static final String[] NAMES = { "in_ambient", "in_sunCount", "in_dynamic", "in_notInTheProgram" };

	private static float draw(final MeshDrawer drawer, final String name, final int component) {
		final UniformRef ref = drawer.program().uniform(name);
		assertFalse(ref.isAbsent(), name);
		return drawer.drawData().data().get(DrawExtrasTest.FLOAT, ref.offset() + 4L * component);
	}

	@Test
	void aProgramWhoseOtherUniformsTheExtrasNameIsDrawnAtTheOffsetsOfTheReflection() {
		final NullDevice device = MeshDrawerTest.device(DrawExtrasTest.program());
		final MeshDrawer drawer = new MeshDrawer(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT);
		final MeshDraw mesh = MeshDrawerTest.mesh(device, false);
		final Surface surface = new Surface(0.25f, DrawExtrasTest.NAMES);
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			final SceneDraw scene = MeshDrawerTest.scene(device, frame, pass);
			assertFalse(drawer.usable(scene), "ege alone does not write in_ambient: the program is the facade's");
			assertFalse(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false)));
			assertTrue(drawer.usable(scene, surface));
			assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).extras(surface)));
		}
		assertEquals(1, device.drawCalls(), "only the draw with the extras was recorded");
		assertEquals(0.25f, DrawExtrasTest.draw(drawer, "in_ambient", 0));
		assertEquals(0.75f, DrawExtrasTest.draw(drawer, "in_ambient", 2));
		final UniformRef count = drawer.program().uniform("in_sunCount");
		assertEquals(2, drawer.drawData().data().get(DrawExtrasTest.INT, count.offset()));
		// an element of an array of structures: its offset is the reflection's (a stride of 16 bytes in std140: a vec3 and a float share a vec4)
		final UniformRef second = drawer.program().uniform("in_dynamic[1].position");
		final UniformRef first = drawer.program().uniform("in_dynamic[0].position");
		assertEquals(16, second.offset() - first.offset());
		assertEquals(4f, DrawExtrasTest.draw(drawer, "in_dynamic[1].position", 0));
		assertEquals(6f, DrawExtrasTest.draw(drawer, "in_dynamic[1].position", 2));
		assertEquals(7.5f, DrawExtrasTest.draw(drawer, "in_dynamic[1].power", 0));
		assertEquals(0f, DrawExtrasTest.draw(drawer, "in_dynamic[0].power", 0), "what was not written stays zero");
		// the transform of ege is in the push constants, the extras did not touch them
		assertEquals(1f, drawer.pushData().data().get(DrawExtrasTest.FLOAT, drawer.program().uniform("in_matrixTransformation").offset()));
	}

	@Test
	void everyUniformEgeDoesNotWriteMustBeNamedOrTheProgramStaysWithTheFacade() {
		// a program with one more uniform the extras do not name
		final NullDevice device = MeshDrawerTest.device(DrawExtrasTest.program("in_bodyLift"));
		final MeshDrawer drawer = new MeshDrawer(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT);
		final Surface partial = new Surface(1f, DrawExtrasTest.NAMES);
		final Surface complete = new Surface(1f, "in_ambient", "in_sunCount", "in_dynamic", "in_notInTheProgram", "in_bodyLift");
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			final SceneDraw scene = MeshDrawerTest.scene(device, frame, pass);
			final MeshDraw mesh = MeshDrawerTest.mesh(device, false);
			assertFalse(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).extras(partial)));
			assertEquals(0, partial.writes, "nothing is written for a program that is refused");
			// two objects that name the uniforms between them are as good as one
			assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).extras(partial, DrawExtrasTest.lift(3f))));
			assertEquals(3f, DrawExtrasTest.draw(drawer, "in_bodyLift", 0));
			assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).extras(complete)));
		}
		assertEquals(2, device.drawCalls());
	}

	@Test
	void aNameTheExtrasDidNotDeclareIsRefused() {
		final NullDevice device = MeshDrawerTest.device(DrawExtrasTest.program());
		final MeshDrawer drawer = new MeshDrawer(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT);
		// it writes in_sunCount and in_dynamic and declares only in_ambient: it must not reach the others
		final DrawExtras liar = new DrawExtras() {
			@Override
			public Set<String> names() {
				return Set.of("in_ambient", "in_sunCount", "in_dynamic");
			}

			@Override
			public long version() {
				return 1;
			}

			@Override
			public void write(final DrawWriter writer) {
				writer.set("in_ambient", Color.WHITE);
				writer.set("in_lights[0].color", Color.WHITE);
			}
		};
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			final SceneDraw scene = MeshDrawerTest.scene(device, frame, pass);
			final IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
					() -> drawer.draw(scene, new MeshDrawer.Request().mesh(MeshDrawerTest.mesh(device, false), false).extras(liar)));
			assertTrue(refused.getMessage().contains("in_lights"), refused.getMessage());
		}
	}

	/** An extras that declares (and writes) the names it is given, the first one first. */
	private static DrawExtras writing(final Set<String> names, final String written) {
		return new DrawExtras() {
			int writes;

			@Override
			public Set<String> names() {
				return names;
			}

			@Override
			public long version() {
				return 1;
			}

			@Override
			public void write(final DrawWriter writer) {
				this.writes++;
				writer.set(written, new Vector3f(1, 1, 1));
			}
		};
	}

	@Test
	void extrasThatNameWhatEgeWritesAreRefusedAndTheFacadeDraws() {
		final NullDevice device = MeshDrawerTest.device(DrawExtrasTest.program());
		final MeshDrawer drawer = new MeshDrawer(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT);
		final MeshDraw mesh = MeshDrawerTest.mesh(device, false);
		// all the uniforms that are not ege's are named, but so are a member of ege's lights, the view block and the push constants
		final Set<String> own = Set.of("in_ambient", "in_sunCount", "in_dynamic");
		for (final String ege : List.of("in_lights", "in_matrixView", "in_matrixTransformation")) {
			final Set<String> names = new HashSet<>(own);
			names.add(ege);
			final DrawExtras greedy = DrawExtrasTest.writing(names, "in_ambient");
			try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
				final SceneDraw scene = MeshDrawerTest.scene(device, frame, pass);
				final int written = drawer.extrasWriteCount();
				assertFalse(drawer.usable(scene, greedy), ege + ": refused, so that a component falls back to the facade");
				assertFalse(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).extras(greedy)), ege);
				assertEquals(written, drawer.extrasWriteCount(), "nothing is written for extras that are refused");
				// the same program with extras that keep to their own names is drawn
				assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).extras(DrawExtrasTest.writing(own, "in_ambient"))));
			}
		}
		assertEquals(3, device.drawCalls(), "only the honest draws were recorded");
	}

	@Test
	void theWriterRefusesWhatEgeWritesEvenWhenTheExtrasDeclaredIt() {
		final NullDevice device = MeshDrawerTest.device(DrawExtrasTest.program());
		final MeshDrawer drawer = new MeshDrawer(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT);
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			final SceneDraw scene = MeshDrawerTest.scene(device, frame, pass);
			// make the program and the binder
			assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(MeshDrawerTest.mesh(device, false), false)
					.extras(DrawExtrasTest.writing(Set.of("in_ambient", "in_sunCount", "in_dynamic"), "in_ambient"))));
			final DrawBinder binder = new DrawBinder(drawer.program(), scene.viewBlock());
			for (final String name : List.of("in_lights[0].color", "in_matrixView", "in_matrixTransformation", "in_shadowCasterCount")) {
				final String member = name.contains("[") ? name.substring(0, name.indexOf('[')) : name;
				final DrawWriter writer = new DrawWriter(binder).allow(Set.of(member));
				final IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, () -> writer.set(name, 1f), name);
				assertTrue(refused.getMessage().contains("ege"), refused.getMessage());
			}
			// a caller's own name is written
			new DrawWriter(binder).allow(Set.of("in_ambient")).set("in_ambient", new Vector3f(1, 2, 3));
		}
	}

	@Test
	void theExtrasAreDecidedOnceForTheSameObjectsNotAtEveryDraw() {
		final NullDevice device = MeshDrawerTest.device(DrawExtrasTest.program());
		final MeshDrawer drawer = new MeshDrawer(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT);
		final MeshDraw mesh = MeshDrawerTest.mesh(device, false);
		final int[] asked = { 0 };
		final Surface counted = new Surface(1f, DrawExtrasTest.NAMES) {
			@Override
			public Set<String> names() {
				asked[0]++;
				return super.names();
			}
		};
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			final SceneDraw scene = MeshDrawerTest.scene(device, frame, pass);
			assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).extras(counted)));
			final int first = asked[0];
			assertTrue(first > 0);
			final List<MeshDrawer.Request> requests = List.of(new MeshDrawer.Request().mesh(mesh, false).extras(counted),
					new MeshDrawer.Request().mesh(mesh, false).extras(counted), new MeshDrawer.Request().mesh(mesh, false).extras(counted));
			for (int i = 0; i < 5; i++) {
				assertTrue(drawer.usable(scene, counted));
				assertTrue(drawer.canDrawAll(scene, requests));
				for (final MeshDrawer.Request request : requests) {
					assertTrue(drawer.draw(scene, request));
				}
			}
			assertEquals(first, asked[0], "the same extras: decided at the first draw, never again");
			// other objects are decided again
			assertFalse(drawer.usable(scene));
			assertTrue(drawer.usable(scene, new Surface(2f, DrawExtrasTest.NAMES)));
			assertTrue(drawer.usable(scene, counted), "and back to the first ones");
		}
	}

	@Test
	void aNullExtrasIsTheSameAsNone() {
		final NullDevice device = MeshDrawerTest.device(DrawExtrasTest.program());
		final MeshDrawer drawer = new MeshDrawer(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT);
		final MeshDraw mesh = MeshDrawerTest.mesh(device, false);
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			final SceneDraw scene = MeshDrawerTest.scene(device, frame, pass);
			assertFalse(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).extras((DrawExtras) null)));
			assertFalse(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).extras((DrawExtras[]) null)));
			assertFalse(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).extras(null, null)));
			final Surface surface = new Surface(1f, DrawExtrasTest.NAMES);
			assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).extras(null, surface, null)), "null entries are skipped");
			assertEquals(1, surface.writes);
		}
	}

	@Test
	void theBlockIsWrittenAgainOnlyWhenTheObjectOrItsVersionChanged() {
		final NullDevice device = MeshDrawerTest.device(DrawExtrasTest.program());
		final MeshDrawer drawer = new MeshDrawer(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT);
		final MeshDraw mesh = MeshDrawerTest.mesh(device, false);
		final Surface a = new Surface(1f, DrawExtrasTest.NAMES);
		final Surface b = new Surface(2f, DrawExtrasTest.NAMES);
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			final SceneDraw scene = MeshDrawerTest.scene(device, frame, pass);
			for (int i = 0; i < 10; i++) {
				assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).extras(a)));
			}
			assertEquals(1, a.writes, "ten draws, the same version: one write, the block keeps its values");
			assertEquals(1, drawer.extrasWriteCount());
			a.change(5f);
			assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).extras(a)));
			assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).extras(a)));
			assertEquals(2, a.writes, "a new version: written again, once");
			assertEquals(5f, DrawExtrasTest.draw(drawer, "in_ambient", 0));
			// another object on the same drawer overwrites: it is written, and then the first is written again
			assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).extras(b)));
			assertEquals(2f, DrawExtrasTest.draw(drawer, "in_ambient", 0));
			assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).extras(a)));
			assertEquals(5f, DrawExtrasTest.draw(drawer, "in_ambient", 0));
			assertEquals(3, a.writes);
			assertEquals(1, b.writes);
			// a draw without extras leaves the block as it is (the same object again then writes nothing)
			assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).extras(a)));
			assertEquals(3, a.writes);
		}
		assertEquals(15, device.drawCalls());
		assertEquals(4, drawer.extrasWriteCount());
	}

	@Test
	void aLegacyProgramHasItsLooseUniformsInTheDrawBlockAndTheSameCodeWritesThem() {
		// the dialect of the facade's programs on the OpenGL device: every loose uniform of the program is in the Draw block
		final BlockLayout draw = BlockLayout.builder("Draw").add("in_lampColor", UniformType.VEC3).add("in_matrixTransformation", UniformType.MAT4)
				.build();
		final ProgramReflection legacy = new ProgramReflection(ShaderDialect.LEGACY, List.of(new VertexInput("in_position", 0, UniformType.VEC3)),
				List.of(new SetLayout(2, List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, draw, 2)))), null);
		final NullDevice device = MeshDrawerTest.device(legacy);
		final MeshDrawer drawer = new MeshDrawer(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT);
		final DrawExtras lamp = new DrawExtras() {
			@Override
			public Set<String> names() {
				return Set.of("in_lampColor");
			}

			@Override
			public long version() {
				return 1;
			}

			@Override
			public void write(final DrawWriter writer) {
				writer.set("in_lampColor", new Color(0.1f, 0.2f, 0.3f, 1f));
			}
		};
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
			final SceneDraw scene = MeshDrawerTest.scene(device, frame, pass);
			final MeshDraw mesh = MeshDrawerTest.mesh(device, false);
			assertFalse(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false)));
			assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).extras(lamp)));
		}
		assertTrue(drawer.isLegacy());
		assertEquals(0.2f, DrawExtrasTest.draw(drawer, "in_lampColor", 1));
		assertEquals(1, device.drawCalls());
	}

	/** A component that gives its extras to the drawer through the base class. */
	private static final class Lamp extends ComponentRender {
		private final MeshDraw mesh;
		boolean drawn;

		Lamp(final MeshDraw mesh) {
			this.mesh = mesh;
			setApiProgram(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT);
		}

		@Override
		public void render(final RenderContext context) {
			final MeshDrawer drawer = apiDrawer(context);
			this.drawn = drawer != null && drawer.draw(context.getScene(), new MeshDrawer.Request().extras(drawExtras()).mesh(this.mesh, false));
		}

		@Override
		public void addFriendComponent(final org.atriasoft.ege.Component component) {
		}

		@Override
		public void removeFriendComponent(final org.atriasoft.ege.Component component) {
		}
	}

	@Test
	void setDrawExtrasOfAComponentReachesItsDraws() {
		final NullDevice device = MeshDrawerTest.device(DrawExtrasTest.program());
		final EngineRender engine = new EngineRender(null);
		final Lamp lamp = new Lamp(MeshDrawerTest.mesh(device, false));
		final Surface surface = new Surface(0.5f, DrawExtrasTest.NAMES);
		engine.componentAdd(lamp);
		try (Frame frame = device.beginFrame()) {
			engine.getSceneDraw().prepare(device, frame);
			try (ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 64, 64))) {
				final SceneDraw scene = engine.getSceneDraw();
				scene.begin(pass, new SceneView("main", new Camera(), Matrix4f.createMatrixPerspective(1.2f, 1.5f, 0.5f, 400f), null), null);
				final RenderContext context = new RenderContext(null, null);
				context.setViewPass(pass);
				context.setScene(scene);
				try {
					lamp.render(context);
					assertFalse(lamp.drawn, "without extras the program is the facade's");
					lamp.setDrawExtras(surface);
					lamp.render(context);
					assertTrue(lamp.drawn, "with them it is drawn through the render API");
				} finally {
					scene.end();
				}
			}
		}
		assertEquals(1, surface.writes);
		assertEquals(1, device.drawCalls());
		final UniformData block = engine.getSceneDraw().drawer(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT).drawData();
		assertEquals(0.5f, block.data().get(DrawExtrasTest.FLOAT, engine.getSceneDraw().drawer(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT).program()
				.uniform("in_ambient").offset()));
	}
}
