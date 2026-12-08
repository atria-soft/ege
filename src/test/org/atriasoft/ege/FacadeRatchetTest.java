package org.atriasoft.ege;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Ratchet on the deprecated facade (gale/doc/RENDER_API.md section 4, lot R2.8): the uses of {@code OpenGL.} and of
 * {@code GlInterop.} in the code of the module (comments, strings and import lines left out; a method reference
 * {@code OpenGL::x} counts like a call) can only go down, so that new code goes to the render API. A count above its ceiling
 * fails (draw through {@code RenderDevice}); a count below it fails too, until the ceiling is lowered to it. A static import of
 * a member of either class (or of all of them) fails outright: it would hide the uses from the count.
 * <p>
 * A third counter (gale/doc/RENDER_R4.md section 1.1, lot R4.3a) counts what the first two do not see, the hidden legacy uses:
 * the imports of {@code org.atriasoft.gale.backend3d} (the facade's types: {@code OpenGL.RenderMode}, {@code OpenGL.Flag},
 * {@code VertexArray}...), the by-name uniform API of {@code ResourceProgram} ({@code uniformMatrix}, {@code uniformFloat},
 * {@code uniformInt}, {@code uniformVector}, {@code uniformColor}, {@code setTexture*}, {@code getUniform}, {@code checkIdValidity}) and {@code ResourceColored3DObject}.
 * Their goal is 0 with the end of lot R4, as the other two.
 */
class FacadeRatchetTest {
	private static final String SOURCE_FOLDER = "src/main";
	/**
	 * Uses of {@code OpenGL.} allowed: debt to remove by lot R4 of gale/doc/RENDER_BACKENDS.md. 166 since dementia's view pass
	 * and ege's are one, in ege: the 8 uses of the facade the pass of a view makes ({@code clearFacadeView}, the blend function
	 * and flags given back to the facade after the API drew) came from dementia's, which lost them. 165 since lot R4.3b: the
	 * meshes of the entities and the casters of the render API draw the shadow maps through gale's render API, the facade is
	 * only set for the casters that still draw through it (one {@code updateAllFlags} less, in {@code ShadowMapResources}). 160 since
	 * lot R4.3c: the seven render components draw through the render API and keep the facade as a fallback, whose seven
	 * {@code updateAllFlags} are one ({@code ComponentRender.flushFacadeFlags}, deprecated with the facade), less the one use of
	 * {@code SceneView.fromFacade} (the projection the callers give the facade). 158 since lot R4.3d: the sky draws through the
	 * render API, and the facade's draw it keeps as the fallback reads the projection of {@code SceneView.fromFacade} and the view of
	 * the camera instead of the facade's two matrices. 145 since lot R4.3f: the thumbnails of the shadow maps and the debug shapes draw
	 * through the render API with no fallback, so the viewport, the flags and the compare mode of the facade they set are gone. 93 since lot
	 * R4.3e: the silhouettes and the effects of the post-process draw through the render API (no framebuffer, no state of the facade
	 * to set and restore around the draws); the two left of the post-process read the viewport of the facade for a legacy view. 62 since
	 * lot R4.3g: the lab renderer draws through the render API (its flags, depth mask, blend function, program and vertex array calls
	 * are gone, the vertex buffers are gale's) and the lab view clears and clips each view through the pass; what is left of the lab are
	 * the calls that give ewol the state it expects (the matrix stack, the viewport and scissor the pass reads under OpenGL, the depth
	 * test and the blend function of the widgets drawn after). 61 since lot R4.3h: the wireframe component draws with the view of
	 * the environment (its projection and its camera), not the facade's matrix stack; the environment gives the view it is handed to
	 * the facade (projection and camera) only where the facade runs. 34 since lot R4.2g: the view pass no longer reads where the facade
	 * draws (the rectangle and the target of the view come from ewol's frame) and no longer gives the facade its blend function and flags
	 * back (gale's tracker does), and the lab view draws no longer through the facade at all; what is left of the 3D widget is the state
	 * the map editors' {@code onDrawScene} expects (the projection, the viewport, the depth test). 28 since lot R4.2h: dementia's views are
	 * drawn through the render API alone, nothing calls {@code ViewPass.clearFacadeView} (the clear of a view through the facade) any more. 32 since the review
	 * of lot R4.2h: {@code FacadeDepth} (4 uses) turns the depth test of the facade on around the fallbacks of the components and of the sky, which no
	 * caller does for them any more. 26 since lot R4.6f: the 3D widget draws nothing through the facade, its block ({@code push},
	 * the projection, the viewport, the depth test, {@code pop}: 6 uses) is gone.
	 */
	private static final int OPENGL_CEILING = 26;
	/**
	 * Uses of {@code GlInterop.} allowed: the OpenGL name of each shadow map, read once per texture by
	 * {@code ShadowMapResources} for every receiver of the facade (pilot 1 of R4, gale/doc/RENDER_API.md section 8); where
	 * the facade draws the view, read by {@code ViewPass} when its pass begins under OpenGL (pilot 4: the wireframe of the
	 * map editors drawn through the render API in the facade's view; dementia's views use the same class since the two passes
	 * were merged, so dementia has none of its own). 1 since lot R4.2g: the view is placed by ewol's frame, not read from the facade; only the shadow maps are left.
	 */
	private static final int GL_INTEROP_CEILING = 1;
	/**
	 * Hidden legacy uses allowed (see the class comment): 71 since lot R4.2g (the 3D widget and the lab view lose their imports of {@code gale.backend3d}), 73 measured since lot R4.3h (the import of {@code OpenGL} of the wireframe
	 * component goes), 74 since lot R4.3g (the lab renderer: its two legacy programs, their by-name
	 * uniforms and its imports of {@code gale.backend3d} go), 106 measured since lot R4.3e (the three programs of the post-process, their
	 * by-name uniforms and the imports of {@code gale.backend3d} of its resources go), 143 since lot R4.3f (the programs, the quad and the by-name uniforms of
	 * the thumbnails go, and the 3 uses of {@code ResourceColored3DObject} with them: none is left in ege), 151 since lot R4.3d (the facade's sky no longer sets the sampler
	 * uniform of its cube, 0 by default: one {@code uniformInt} and one {@code getUniform} less), 153 since lot R4.3c (the imports of {@code OpenGL} of the seven
	 * render components went with their {@code updateAllFlags}; 160 before), 160 measured (161 before lot R4.3b, which drew the meshes of the
	 * entities without the by-name uniforms of the depth program of the facade) with the pattern of loader3d's ratchet (49 imports of
	 * {@code gale.backend3d}, 3 uses of {@code ResourceColored3DObject}, 109 by-name calls: {@code uniform*}, {@code setTexture*},
	 * {@code getUniform}, {@code checkIdValidity}, in the files that name a {@code ResourceProgram}), debt that lots R4.3b to R4.3g
	 * remove file by file. It was 115 with the first pattern of lot R4.3a, which missed {@code setTexture1}, {@code setTexture2D*}
	 * and {@code getUniform} and a space before the parenthesis. 70 since the import of {@code OpenGL} {@code ViewPass} kept is gone with
	 * {@code clearFacadeView}. 72 since the review of lot R4.2h ({@code FacadeDepth} imports {@code OpenGL} and {@code OpenGL.Flag}). 70 since lot R4.6f: the 3D widget no longer imports
	 * {@code OpenGL} and {@code OpenGL.Flag}.
	 */
	private static final int HIDDEN_CEILING = 70;

	/** An import statement: the names it brings in are not uses, only the code that follows is. */
	private static final Pattern IMPORT = Pattern.compile("\\bimport\\s[^;]*;");
	/** An import of a type of the facade's package, nested types and static imports included. */
	private static final Pattern BACKEND3D_IMPORT = Pattern.compile("\\bimport\\s+(?:static\\s+)?org\\.atriasoft\\.gale\\.backend3d\\.[^;]*;");
	/** A program, in a file that uses one. */
	private static final Pattern PROGRAM = Pattern.compile("(?<![\\w$])ResourceProgram(?![\\w$])");
	/** The by-name API of {@code ResourceProgram}: uniform writers, texture binders and lookups (not {@code uniform(name)} of the render API). */
	private static final String BY_NAME = "(?:uniform(?:Matrix|Float|Int|Vector|Color)\\w*|setTexture\\w*|getUniform|checkIdValidity)";
	private static final Pattern BY_NAME_UNIFORMS = Pattern.compile("\\." + BY_NAME + "\\s*\\(");
	/**
	 * The same, called on a program reached through a getter ({@code x.getProgram().uniformFloat(...)}), in a file that never names
	 * {@code ResourceProgram}: the limit of a count that does not resolve types.
	 */
	private static final Pattern BY_NAME_UNIFORMS_OF_GETTER = Pattern.compile("\\.get\\w*Program\\w*\\s*\\(\\s*\\)\\s*\\." + BY_NAME + "\\s*\\(");
	/** The facade's debug drawer. */
	private static final Pattern COLORED_3D_OBJECT = Pattern.compile("(?<![\\w$])ResourceColored3DObject(?![\\w$])");

	/** A static import of anything of the facade or of GlInterop, nested types included, or of all of it. */
	private static final Pattern STATIC_IMPORT = Pattern
			.compile("\\bimport\\s+static\\s[^;]*(?<![\\w$])(?:OpenGL|GlInterop)(?![\\w$])[^;]*;");

	/**
	 * The code of a Java source: its comments, strings, text blocks and characters each become a space.
	 * @param source the source
	 * @return the code alone
	 */
	static String code(final String source) {
		final StringBuilder out = new StringBuilder(source.length());
		final int length = source.length();
		int i = 0;
		while (i < length) {
			final char c = source.charAt(i);
			if (source.startsWith("//", i)) {
				while (i < length && source.charAt(i) != '\n') {
					i++;
				}
				out.append(' ');
			} else if (source.startsWith("/*", i)) {
				final int end = source.indexOf("*/", i + 2);
				i = end < 0 ? length : end + 2;
				out.append(' ');
			} else if (source.startsWith("\"\"\"", i)) {
				final int end = source.indexOf("\"\"\"", i + 3);
				i = end < 0 ? length : end + 3;
				out.append(' ');
			} else if (c == '"' || c == '\'') {
				i++;
				while (i < length && source.charAt(i) != c && source.charAt(i) != '\n') {
					if (source.charAt(i) == '\\') {
						i++;
					}
					i++;
				}
				i++;
				out.append(' ');
			} else {
				out.append(c);
				i++;
			}
		}
		return out.toString();
	}

	/** A use of a class of the facade: a member ({@code OpenGL.x}) or a method reference ({@code OpenGL::x}). */
	private static Pattern use(final String name) {
		return Pattern.compile("(?<![\\w$])" + name + "(?:\\.|::)");
	}

	private static int count(final Pattern pattern, final String code) {
		final Matcher matcher = pattern.matcher(code);
		int count = 0;
		while (matcher.find()) {
			count++;
		}
		return count;
	}

	private static void check(final String name, final int ceiling, final Map<String, Integer> perFile, final List<String> errors) {
		final int count = perFile.values().stream().mapToInt(Integer::intValue).sum();
		if (count > ceiling) {
			final List<String> files = perFile.entrySet().stream().sorted(Map.Entry.<String, Integer> comparingByValue(Comparator.reverseOrder()))
					.limit(15).map(entry -> entry.getValue() + " " + entry.getKey()).toList();
			errors.add(count + " uses of " + name + " in " + FacadeRatchetTest.SOURCE_FOLDER + ", " + ceiling + " allowed: new code draws through the"
					+ " render API (org.atriasoft.gale.render.RenderDevice, gale/doc/RENDER_API.md). Most uses: " + files);
		} else if (count < ceiling) {
			errors.add(count + " uses of " + name + " left, below the ceiling " + ceiling + ": lower it to " + count + " in " + FacadeRatchetTest.class.getSimpleName());
		}
	}

	/**
	 * The hidden legacy uses of a source: the imports of the facade's package (in the code with its imports), the by-name uniform
	 * calls and the debug drawer (in the body, imports left out).
	 */
	static int hidden(final String code, final String body) {
		int hidden = FacadeRatchetTest.count(FacadeRatchetTest.BACKEND3D_IMPORT, code) + FacadeRatchetTest.count(FacadeRatchetTest.COLORED_3D_OBJECT, body);
		// the same pattern as loader3d's: any by-name call in a file that names a ResourceProgram, only those on a program getter elsewhere
		if (FacadeRatchetTest.PROGRAM.matcher(body).find()) {
			hidden += FacadeRatchetTest.count(FacadeRatchetTest.BY_NAME_UNIFORMS, body);
		} else {
			hidden += FacadeRatchetTest.count(FacadeRatchetTest.BY_NAME_UNIFORMS_OF_GETTER, body);
		}
		return hidden;
	}

	@Test
	void theUsesOfTheFacadeOnlyGoDown() throws IOException {
		final Path root = Paths.get(FacadeRatchetTest.SOURCE_FOLDER);
		assertTrue(Files.isDirectory(root), "source folder not found: " + root.toAbsolutePath());
		final Pattern openGl = FacadeRatchetTest.use("OpenGL");
		final Pattern glInterop = FacadeRatchetTest.use("GlInterop");
		final List<String> staticImports = new ArrayList<>();
		final Map<String, Integer> openGlUses = new TreeMap<>();
		final Map<String, Integer> glInteropUses = new TreeMap<>();
		final Map<String, Integer> hiddenUses = new TreeMap<>();
		int files = 0;
		try (Stream<Path> walk = Files.walk(root)) {
			for (final Path file : walk.filter(path -> path.toString().endsWith(".java")).toList()) {
				final String relative = root.relativize(file).toString().replace('\\', '/');
				files++;
				final String code = FacadeRatchetTest.code(Files.readString(file, StandardCharsets.UTF_8));
				if (FacadeRatchetTest.STATIC_IMPORT.matcher(code).find()) {
					staticImports.add(relative);
				}
				final String body = FacadeRatchetTest.IMPORT.matcher(code).replaceAll(" ");
				openGlUses.merge(relative, FacadeRatchetTest.count(openGl, body), Integer::sum);
				glInteropUses.merge(relative, FacadeRatchetTest.count(glInterop, body), Integer::sum);
				hiddenUses.merge(relative, FacadeRatchetTest.hidden(code, body), Integer::sum);
			}
		}
		assertTrue(files > 76, "the scan must see the whole module, saw " + files + " files");
		openGlUses.values().removeIf(count -> count == 0);
		glInteropUses.values().removeIf(count -> count == 0);
		hiddenUses.values().removeIf(count -> count == 0);
		final List<String> errors = new ArrayList<>();
		if (!staticImports.isEmpty()) {
			errors.add("static import of OpenGL or GlInterop (it hides the uses from the count; write OpenGL.x): " + staticImports);
		}
		FacadeRatchetTest.check("OpenGL.", FacadeRatchetTest.OPENGL_CEILING, openGlUses, errors);
		FacadeRatchetTest.check("GlInterop.", FacadeRatchetTest.GL_INTEROP_CEILING, glInteropUses, errors);
		FacadeRatchetTest.check("hidden legacy (backend3d imports, by-name uniforms, ResourceColored3DObject)", FacadeRatchetTest.HIDDEN_CEILING,
				hiddenUses, errors);
		assertTrue(errors.isEmpty(), String.join("\n", errors));
	}

	@Test
	void commentsAndStringsAreNotCounted() {
		final String source = "// OpenGL.clear\n/* OpenGL.flush */ String a = \"OpenGL.x\"; char b = '\\''; OpenGL.lock(); MyOpenGL.y();"
				+ " a.OpenGL.z(); String c = \"\"\"\nOpenGL.w\n\"\"\";";
		assertEquals(2, FacadeRatchetTest.count(FacadeRatchetTest.use("OpenGL"), FacadeRatchetTest.code(source)), "OpenGL.lock and a.OpenGL.z only");
	}

	@Test
	void methodReferencesCountAndImportsDoNot() {
		final String source = "import org.atriasoft.gale.backend3d.OpenGL;\nimport org.atriasoft.gale.backend3d.OpenGL.Flag;\n"
				+ "class A { void f() { run(OpenGL::lock); OpenGL.lock(); Supplier<Object> s = GlInterop::capacityFor; } }";
		final String body = FacadeRatchetTest.IMPORT.matcher(FacadeRatchetTest.code(source)).replaceAll(" ");
		assertEquals(2, FacadeRatchetTest.count(FacadeRatchetTest.use("OpenGL"), body), "OpenGL::lock and OpenGL.lock, not the imports");
		assertEquals(1, FacadeRatchetTest.count(FacadeRatchetTest.use("GlInterop"), body), "GlInterop::capacityFor");
	}

	@Test
	void aStaticImportOfTheFacadeIsFound() {
		for (final String statement : List.of("import static org.atriasoft.gale.backend3d.OpenGL.*;", "import static org.atriasoft.gale.backend3d.OpenGL.clear;",
				"import static org.atriasoft.gale.backend3d.OpenGL.Flag.flag_blend;", "import static org.atriasoft.gale.render.gl.GlInterop.glName;",
				"import  static  org.atriasoft.gale.render.gl.GlInterop.*;")) {
			assertTrue(FacadeRatchetTest.STATIC_IMPORT.matcher(FacadeRatchetTest.code(statement)).find(), statement);
		}
		for (final String statement : List.of("import org.atriasoft.gale.backend3d.OpenGL;", "import static org.atriasoft.etk.Color.BLACK;",
				"import static org.atriasoft.gale.backend3d.MyOpenGL.x;")) {
			assertFalse(FacadeRatchetTest.STATIC_IMPORT.matcher(FacadeRatchetTest.code(statement)).find(), statement);
		}
	}

	@Test
	void theHiddenLegacyUsesAreFound() {
		final String source = "import org.atriasoft.gale.backend3d.OpenGL;\nimport org.atriasoft.gale.backend3d.OpenGL.RenderMode;\n"
				+ "import static org.atriasoft.gale.backend3d.OpenGL.Flag.flag_blend;\nimport org.atriasoft.gale.resource.ResourceColored3DObject;\n"
				+ "class A { void f(ResourceProgram p, ResourceColored3DObject o) { p.uniformMatrix(1, m); p.uniformFloat(2, 1f); p.uniformInt(3, 1);"
				+ " p.uniformVector(4, v); p.uniformColor(5, c); p.uniformColorRGB(6, c); p.setTexture(7, 1, 0); p.setTexture0(8, 1);"
				+ " p.setTexture1(9, 1); p.setTexture2DCompareNone(); p.getUniform(\"a\"); p.checkIdValidity(1); p.uniformFloat (10, 1f);"
				+ " p.uniform(\"name\"); // p.uniformInt(9, 1)\n } }";
		final String code = FacadeRatchetTest.code(source);
		final String body = FacadeRatchetTest.IMPORT.matcher(code).replaceAll(" ");
		assertEquals(3, FacadeRatchetTest.count(FacadeRatchetTest.BACKEND3D_IMPORT, code), "the three imports of the facade's package, static included");
		assertEquals(13, FacadeRatchetTest.count(FacadeRatchetTest.BY_NAME_UNIFORMS, body),
				"the by-name writers, setTexture1 and setTexture2D*, getUniform, checkIdValidity, a space before the parenthesis; not uniform(name)");
		assertEquals(1, FacadeRatchetTest.count(FacadeRatchetTest.COLORED_3D_OBJECT, body), "the parameter, not the import");
		assertEquals(17, FacadeRatchetTest.hidden(code, body));
	}

	@Test
	void theByNameCallsOfAFileWithoutAProgramAreThoseOfAProgramGetter() {
		final String source = "class A { void f(Material m, Component c) { m.setTexture0(1, 2); m.setTexture(3); c.getUniform(\"a\");"
				+ " c.getProgram().uniformFloat(4, 1f); c.getRenderProgram ( ).setTexture1(5, 1); } }";
		final String code = FacadeRatchetTest.code(source);
		final String body = FacadeRatchetTest.IMPORT.matcher(code).replaceAll(" ");
		assertEquals(2, FacadeRatchetTest.hidden(code, body), "the two calls on a getter of a program; the material's setTexture is not a program's");
	}
}
