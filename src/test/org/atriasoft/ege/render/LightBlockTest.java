package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;

import org.atriasoft.ege.Ege;
import org.atriasoft.ege.Light;
import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.UniformRef;
import org.atriasoft.gale.render.nil.NullDevice;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The lights block of {@code ege:lights.glsl} as the build reflects it (the real {@code .refl.json} of a native program of the
 * scene check that includes it, not a hand-built reflection): the struct {@code Light} is 80 bytes in std140, its members
 * at the offsets written here by hand, and {@link LightBlock} writes exactly those bytes.
 */
class LightBlockTest {
	private static final Path BUILT = Path.of("target", "test-classes", "resources", "sceneCheck", "data");
	private static final int STRIDE = 80;

	@BeforeAll
	static void libraries() {
		Gale.init();
		Ege.init();
	}

	private static ShaderProgram program(final NullDevice device) {
		// the build outputs of the scene check's native program, next to its sources (its includes name the libraries gale and ege)
		return device.loadProgram(new Uri("FILE", LightBlockTest.BUILT.resolve("shadowMaterialNative.vert").toAbsolutePath().toString()),
				new Uri("FILE", LightBlockTest.BUILT.resolve("shadowMaterialNative.frag").toAbsolutePath().toString()));
	}

	/** Put a vec3 at an offset (std140: a vec3 takes 12 bytes, and the next scalar may use the fourth word). */
	private static void vec3(final ByteBuffer out, final int at, final float x, final float y, final float z) {
		out.putFloat(at, x).putFloat(at + 4, y).putFloat(at + 8, z);
	}

	@Test
	void theRealReflectionHasTheStd140OffsetsOfALight() {
		final ShaderProgram program = LightBlockTest.program(new NullDevice());
		final int[][] members = { { 0, 0 }, { 16, 1 }, { 32, 2 }, { 48, 3 } };
		final String[] vectors = { "color", "position", "attenuation", "direction" };
		for (int light = 0; light < LightBlock.LIGHTS; light++) {
			for (int i = 0; i < vectors.length; i++) {
				final UniformRef ref = program.uniform("in_lights[" + light + "]." + vectors[i]);
				assertFalse(ref.isAbsent(), vectors[i]);
				assertEquals(2, ref.set());
				assertEquals(light * LightBlockTest.STRIDE + members[i][0], ref.offset(), "light " + light + " " + vectors[i]);
			}
			assertEquals(light * LightBlockTest.STRIDE + 60, program.uniform("in_lights[" + light + "].cutoffCos").offset());
			assertEquals(light * LightBlockTest.STRIDE + 64, program.uniform("in_lights[" + light + "].cutoffCosInner").offset());
			assertEquals(light * LightBlockTest.STRIDE + 68, program.uniform("in_lights[" + light + "].radius").offset(), "radius at +68");
			assertEquals(light * LightBlockTest.STRIDE + 72, program.uniform("in_lights[" + light + "].range").offset(), "range at +72");
		}
		// the struct stays 80 bytes: the range takes the last word, the array of 8 lights ends at 640
		assertEquals(LightBlock.LIGHTS * LightBlockTest.STRIDE, program.reflection().set(2).binding(0).block().size(),
				"the Draw block is the 8 lights of 80 bytes, the range did not grow it");
	}

	@Test
	void theBlockHoldsTheBytesOfStd140() {
		final ShaderProgram program = LightBlockTest.program(new NullDevice());
		final DrawBinder binder = new DrawBinder(program, new ViewSet0().block());
		final LightBlock block = new LightBlock(binder);
		assertTrue(block.isPresent());
		final Light sun = new Light(new Color(0.25f, 0.5f, 0.75f, 1f), new Vector3f(1, 2, 3), new Vector3f(1, 0.1f, 0.01f));
		sun.setDirection(new Vector3f(0, -1, 0));
		sun.setCutoffCos(0.9f);
		sun.setCutoffCosInner(0.95f);
		sun.setRadius(12f);
		sun.setRange(150f);
		final Light[] lights = new Light[LightBlock.LIGHTS];
		lights[1] = sun;
		block.write(lights);

		// by hand: the lights the entity does not have have no colour and an attenuation of 1, the sun is the light 1
		final ByteBuffer expected = ByteBuffer.allocate(LightBlock.LIGHTS * LightBlockTest.STRIDE).order(ByteOrder.LITTLE_ENDIAN);
		for (int i = 0; i < LightBlock.LIGHTS; i++) {
			final int at = i * LightBlockTest.STRIDE;
			if (i == 1) {
				LightBlockTest.vec3(expected, at, 0.25f, 0.5f, 0.75f);
				LightBlockTest.vec3(expected, at + 16, 1, 2, 3);
				LightBlockTest.vec3(expected, at + 32, 1, 0.1f, 0.01f);
				LightBlockTest.vec3(expected, at + 48, 0, -1, 0);
				expected.putFloat(at + 60, 0.9f).putFloat(at + 64, 0.95f).putFloat(at + 68, 12f).putFloat(at + 72, 150f);
			} else {
				LightBlockTest.vec3(expected, at + 32, 1, 0, 0);
			}
		}
		final byte[] written = new byte[expected.capacity()];
		binder.draw().data().asSlice(0, written.length).asByteBuffer().get(written);
		assertArrayEquals(expected.array(), written, "the 8 lights, 80 bytes each");
		assertEquals(12f, binder.draw().data().get(ValueLayout.JAVA_FLOAT_UNALIGNED, LightBlockTest.STRIDE + 68));
		assertEquals(150f, binder.draw().data().get(ValueLayout.JAVA_FLOAT_UNALIGNED, LightBlockTest.STRIDE + 72), "the range, 4 bytes after the radius");
		assertEquals(0f, binder.draw().data().get(ValueLayout.JAVA_FLOAT_UNALIGNED, 72), "a light the entity does not have has no range");
	}
}
