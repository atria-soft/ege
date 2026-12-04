package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.List;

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
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.UniformRef;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.gale.render.shader.ViewScene;
import org.junit.jupiter.api.Test;

/**
 * The one writer of the uniforms of ege's drawers on the null device: the same names resolve to the view block (set 0), the
 * {@code Draw} block (set 2) or the push constants of a native program, and to the {@code Draw} block alone of a legacy one, and
 * the same code writes both.
 */
class DrawBinderTest {
	private static final ValueLayout.OfFloat FLOAT = ValueLayout.JAVA_FLOAT_UNALIGNED;

	private static BlockLayout lightStruct() {
		return BlockLayout.builder("Light").add("color", UniformType.VEC4).add("position", UniformType.VEC3).add("attenuation", UniformType.VEC3)
				.buildStruct();
	}

	/** What the build says of a native program of ege: set 0 the view, set 1 the material, set 2 the lights, the transform pushed. */
	private static ProgramReflection nativeProgram() {
		final BlockLayout material = BlockLayout.builder("Material").add("in_ambient", UniformType.VEC4).add("in_diffuse", UniformType.VEC4).build();
		final BlockLayout draw = BlockLayout.builder("Draw").addStruct("in_lights", DrawBinderTest.lightStruct(), 8).add("in_time", UniformType.FLOAT)
				.build();
		final BlockLayout push = BlockLayout.builder("Push").add("in_matrixTransformation", UniformType.MAT4).build();
		return new ProgramReflection(ShaderDialect.NATIVE, List.of(),
				List.of(ViewScene.set0(),
						new SetLayout(1, List.of(BindingLayout.block(0, BindingKind.BUFFER_BLOCK, material, 1),
								BindingLayout.textures(1, "in_texture0", 1, TextureKind.TEXTURE_2D, false, 0))),
						new SetLayout(2, List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, draw, 2)))),
				push);
	}

	/** What the OpenGL device reads from a legacy program: every loose uniform in the Draw block of set 2. */
	private static ProgramReflection legacyProgram() {
		final BlockLayout draw = BlockLayout.builder("DrawUniforms").add("in_matrixTransformation", UniformType.MAT4)
				.add("in_matrixProjection", UniformType.MAT4).add("in_matrixView", UniformType.MAT4)
				.addStruct("in_lights", DrawBinderTest.lightStruct(), 8).build();
		return new ProgramReflection(ShaderDialect.LEGACY, List.of(),
				List.of(new SetLayout(2, List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, draw, 16)))), null);
	}

	private static float[] floats(final UniformData block, final long offset, final int count) {
		final MemorySegment data = block.data();
		final float[] values = new float[count];
		for (int i = 0; i < count; i++) {
			values[i] = data.get(DrawBinderTest.FLOAT, offset + 4L * i);
		}
		return values;
	}

	/** What an ege drawer writes for an entity: the same calls whatever the dialect of the program. */
	private static void writeEntity(final DrawBinder binder, final Matrix4f view, final Matrix4f transform) {
		binder.set("in_matrixView", view);
		binder.set("in_matrixTransformation", transform);
		binder.set("in_lights[1].color", new Color(0.25f, 0.5f, 0.75f, 1f));
		binder.set("in_lights[1].position", new Vector3f(1, 2, 3));
		binder.set("in_lights[1].radius", 12f);
	}

	@Test
	void aNativeProgramWhoseSetZeroIsNotTheViewSetIsRefusedByName() {
		final NullDevice device = new NullDevice();
		// a set 0 of its own: a View block with fewer members than gale:view_scene.glsl's, and no shadow maps
		final BlockLayout view = BlockLayout.builder("View").add("in_matrixProjection", UniformType.MAT4).add("in_matrixView", UniformType.MAT4).build();
		final ProgramReflection other = new ProgramReflection(ShaderDialect.NATIVE, List.of(),
				List.of(new SetLayout(0, List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, view, 0)))), null);
		final ShaderProgram program = device.createProgram("ownView", other);
		final IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, () -> new DrawBinder(program, new ViewSet0().block()));
		assertTrue(refused.getMessage().contains("ownView") && refused.getMessage().contains("ViewScene.set0()"), refused.getMessage());
		// the view set as gale gives it, and a program without a set 0, are accepted
		assertNotNull(new DrawBinder(device.createProgram("native", DrawBinderTest.nativeProgram()), new ViewSet0().block()));
		assertNotNull(new DrawBinder(device.createProgram("legacy", DrawBinderTest.legacyProgram()), null));
	}

	@Test
	void aNativeProgramsNamesFindTheirSetAndTheirOffset() {
		final NullDevice device = new NullDevice();
		final ShaderProgram program = device.createProgram("native", DrawBinderTest.nativeProgram());
		final ViewSet0 set0 = new ViewSet0();
		final DrawBinder binder = new DrawBinder(program, set0.block());
		final UniformRef view = binder.ref("in_matrixView");
		assertEquals(0, view.set());
		assertEquals(64, view.offset(), "the offset of gale:view_scene.glsl");
		assertEquals(0, binder.ref("in_matrixProjection").set());
		assertEquals(0, binder.ref("in_shadowCasterCount").set());
		assertEquals(UniformRef.PUSH_CONSTANTS, binder.ref("in_matrixTransformation").set());
		final UniformRef color = binder.ref("in_lights[1].color");
		assertEquals(2, color.set());
		assertEquals(1, binder.ref("in_ambient").set(), "the block of the material");
		assertSame(binder.ref("in_matrixView"), binder.ref("in_matrixView"), "resolved once");
		assertTrue(binder.has("in_lights[7].position"));
		assertFalse(binder.has("in_lights[8].position"), "8 lights");
		assertFalse(binder.has("in_lights[1].range"), "a member the program does not have");
		assertTrue(binder.ref("nothing").isAbsent());
		assertSame(set0.block(), binder.view());
		assertNotNull(binder.draw());
		assertNotNull(binder.push());
		assertEquals(64, binder.push().layout().size());
	}

	@Test
	void theSameCodeWritesANativeAndALegacyProgram() {
		final NullDevice device = new NullDevice();
		final Matrix4f view = Matrix4f.createMatrixScale(4, 5, 6);
		final Matrix4f transform = Matrix4f.createMatrixScale(7, 8, 9);

		final ViewSet0 set0 = new ViewSet0();
		final DrawBinder nativeBinder = new DrawBinder(device.createProgram("native", DrawBinderTest.nativeProgram()), set0.block());
		DrawBinderTest.writeEntity(nativeBinder, view, transform);
		// the view in the block of set 0, the transform in the push constants, the lights in the Draw block
		assertArrayEquals(view.asArrayTransposed(), DrawBinderTest.floats(set0.block(), 64, 16), 0f);
		assertArrayEquals(transform.asArrayTransposed(), DrawBinderTest.floats(nativeBinder.push(), 0, 16), 0f);
		final long light1 = nativeBinder.ref("in_lights[1].color").offset();
		assertArrayEquals(new float[] { 0.25f, 0.5f, 0.75f, 1f }, DrawBinderTest.floats(nativeBinder.draw(), light1, 4), 0f);
		assertArrayEquals(new float[] { 1, 2, 3 }, DrawBinderTest.floats(nativeBinder.draw(), nativeBinder.ref("in_lights[1].position").offset(), 3), 0f);

		final DrawBinder legacy = new DrawBinder(device.createProgram("legacy", DrawBinderTest.legacyProgram()), null);
		DrawBinderTest.writeEntity(legacy, view, transform);
		assertNull(legacy.view(), "a legacy program has no set 0");
		assertNull(legacy.push());
		assertEquals(2, legacy.ref("in_matrixView").set(), "its loose uniforms are the Draw block");
		assertEquals(2, legacy.ref("in_matrixTransformation").set());
		assertArrayEquals(view.asArrayTransposed(), DrawBinderTest.floats(legacy.draw(), legacy.ref("in_matrixView").offset(), 16), 0f);
		assertArrayEquals(transform.asArrayTransposed(), DrawBinderTest.floats(legacy.draw(), legacy.ref("in_matrixTransformation").offset(), 16), 0f);
		assertArrayEquals(new float[] { 0.25f, 0.5f, 0.75f, 1f }, DrawBinderTest.floats(legacy.draw(), legacy.ref("in_lights[1].color").offset(), 4), 0f);
		// radius is not in this program's light: ignored, as the legacy programs that do not declare it
		assertTrue(legacy.ref("in_lights[1].radius").isAbsent());
	}

	@Test
	void aNameOfSetOneIsNotWrittenByTheBinder() {
		final NullDevice device = new NullDevice();
		final DrawBinder binder = new DrawBinder(device.createProgram("native", DrawBinderTest.nativeProgram()), new ViewSet0().block());
		assertThrows(IllegalArgumentException.class, () -> binder.set("in_ambient", new Color(1, 1, 1, 1)),
				"the static block of the material is written with the material");
	}

	@Test
	void aNativeProgramNeedsTheViewBlock() {
		final NullDevice device = new NullDevice();
		final ShaderProgram program = device.createProgram("native", DrawBinderTest.nativeProgram());
		assertThrows(IllegalArgumentException.class, () -> new DrawBinder(program, null));
		// the block of another layout is the caller's mistake, not checked here: the program of ege always takes ViewSet0's
	}

	@Test
	void aProgramWithoutDrawBlockOrPushHasNeitherAndAbsentNamesAreIgnored() {
		final NullDevice device = new NullDevice();
		final ShaderProgram program = device.createProgram("bare", new ProgramReflection(ShaderDialect.NATIVE, List.of(), List.of(), null));
		final DrawBinder binder = new DrawBinder(program, null);
		assertNull(binder.draw());
		assertNull(binder.push());
		binder.set("in_matrixView", Matrix4f.IDENTITY);
		binder.set("in_time", 1f);
		binder.set("in_count", 3);
	}

	@Test
	void bindSendsTheDrawBlockAndThePushConstantsToThePass() {
		final NullDevice device = new NullDevice();
		final ShaderProgram program = device.createProgram("native", DrawBinderTest.nativeProgram());
		final DrawBinder binder = new DrawBinder(program, new ViewSet0().block());
		DrawBinderTest.writeEntity(binder, Matrix4f.IDENTITY, Matrix4f.IDENTITY);
		try (Frame frame = device.beginFrame(); ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 64, 64))) {
			binder.bind(view.encoder());
		}
		assertEquals(1, device.passCount());
	}
}
