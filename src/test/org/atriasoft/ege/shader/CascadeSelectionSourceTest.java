package org.atriasoft.ege.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.atriasoft.ege.engines.EngineShadow;
import org.atriasoft.ege.shadow.ShadowConfig;
import org.junit.jupiter.api.Test;

/**
 * The cascade selection of the two cascade files is straight-line code over constant indices (a guard on the source: the
 * pictures are the job of the scene check and of dementia's reference images). It was written after what was observed on Mesa
 * lavapipe (26.3.1), whose fragment JIT faulted at the address 8 with a loop over {@code in_cascadeSplits[i]}; the cause is
 * not pinned (RENDER_R4_GAME.md section 9, RENDER_VULKAN.md R6.10). The selection reads one split per cascade but the last, so
 * it is tied to the cascade limit of the engine: a limit that moves must fail here, not silently in the shader.
 */
class CascadeSelectionSourceTest {
	private static final Path SHADOW = Path.of("src/resources/resources/ege/data/shadow");
	private static final Pattern SPLIT_INDEX = Pattern.compile("in_cascadeSplits\\[([^\\]]*)\\]");

	private static String body(final String file) throws IOException {
		final String source = Files.readString(SHADOW.resolve(file), StandardCharsets.UTF_8);
		final int start = source.indexOf("int selectCascade(");
		assertTrue(start >= 0, file + " has selectCascade");
		final int end = source.indexOf("\n}\n", start);
		assertTrue(end > start, file + ": the end of selectCascade");
		return source.substring(start, end + 3);
	}

	@Test
	void theTwoFilesSelectTheSameWay() throws IOException {
		assertEquals(body("csm.glsl"), body("csm_view.glsl"));
	}

	@Test
	void theSelectionHasNoLoop() throws IOException {
		for (final String file : new String[] { "csm.glsl", "csm_view.glsl" }) {
			final String code = body(file).replaceAll("(?m)//.*$", "");
			assertFalse(Pattern.compile("\\b(for|while|do)\\b").matcher(code).find(), file + ": no loop in selectCascade");
		}
	}

	@Test
	void theSplitsAreReadOnceWithConstantIndices() throws IOException {
		for (final String file : new String[] { "csm.glsl", "csm_view.glsl" }) {
			final String code = body(file).replaceAll("(?m)//.*$", "");
			final Matcher reads = SPLIT_INDEX.matcher(code);
			int count = 0;
			while (reads.find()) {
				assertTrue(reads.group(1).matches("[0-9]+"), file + ": the index " + reads.group(1) + " is not a constant");
				count++;
			}
			assertEquals(EngineShadow.MAX_CASCADES - 1, count, file + ": one read for each split of the engine's cascade limit");
		}
	}

	@Test
	void theCascadeLimitIsTheSameInTheShadersTheEngineAndTheConfig() throws IOException {
		final Pattern limit = Pattern.compile("const int MAX_CASCADES = (\\d+);");
		for (final String file : new String[] { "csm.glsl", "csm_view.glsl" }) {
			final Matcher found = limit.matcher(Files.readString(SHADOW.resolve(file), StandardCharsets.UTF_8));
			assertTrue(found.find(), file + " declares MAX_CASCADES");
			assertEquals(EngineShadow.MAX_CASCADES, Integer.parseInt(found.group(1)), file + ": MAX_CASCADES of the shader and of the engine");
		}
		final ShadowConfig config = new ShadowConfig();
		config.setCascadeCount(Integer.MAX_VALUE);
		assertEquals(EngineShadow.MAX_CASCADES, config.getCascadeCount(), "the clamp of ShadowConfig");
	}
}
