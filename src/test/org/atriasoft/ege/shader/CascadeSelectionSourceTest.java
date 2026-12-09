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

import org.junit.jupiter.api.Test;

/**
 * The cascade selection of the two cascade files is straight-line code over constant indices (a guard on the source: the
 * pictures are the job of the scene check and of dementia's reference images). Mesa lavapipe (26.3.1) faults at the address 8
 * in the JIT of a fragment shader that reads a uniform block inside a loop or a branch that some pixels of a group of 8 skip
 * (the first one among them): a loop over {@code in_cascadeSplits[i]} did, whatever the way the near plane was got (RENDER_R4_GAME.md
 * section 9, RENDER_VULKAN.md R6.10).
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
			assertEquals(3, count, file + ": one read for each of the 3 splits");
		}
	}
}
