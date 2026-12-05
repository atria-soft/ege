package sample.atriasoft.ege;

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
 * Ratchet on the deprecated facade for the samples (gale/doc/RENDER_R4.md section 8.11, lot R4.3i): the same three counters as the
 * one of ege (the module's {@code FacadeRatchetTest}): the uses of {@code OpenGL.} and of {@code GlInterop.} in the code of the
 * samples (comments, strings and import lines left out; a method reference {@code OpenGL::x} counts like a call), and the hidden
 * legacy uses (the imports of {@code org.atriasoft.gale.backend3d}, the by-name uniform API of {@code ResourceProgram} and
 * {@code ResourceColored3DObject}). Three more counters close what a sample could still do to keep a legacy path (lot R4.3i review):
 * the legacy render constructors (a {@code ComponentRender...} built with two Uris, or with four whose legacy pair is not
 * {@code null}: both give the component a fallback on the facade), the legacy program calls ({@code ResourceProgram.create},
 * {@code use()}, {@code sendAttribute}), and the shaders of the samples' sources and resources whose first line is not
 * {@code #version 450} (a sample shader is native). The samples draw through the frame graph of ege and gale's render API, so every
 * ceiling is 0: a sample that draws through the facade again fails here. A static import of a member of either class (or of all
 * of them) fails outright: it would hide the uses from the count.
 */
class FacadeRatchetTest {
	private static final String SOURCE_FOLDER = "src/main";
	/** Uses of {@code OpenGL.} allowed: none since lot R4.3i (the samples draw through {@code SampleView} and the frame graph). */
	private static final int OPENGL_CEILING = 0;
	/** Uses of {@code GlInterop.} allowed: none. */
	private static final int GL_INTEROP_CEILING = 0;
	/** Hidden legacy uses allowed: none since lot R4.3i (the debug squares of the collision and loxel samples are deleted, the shadow test draws its lines with {@code ShapeRenderer}). */
	private static final int HIDDEN_CEILING = 0;
	/** Legacy render constructors allowed: none (a component built with a legacy program can fall back to the facade). */
	private static final int LEGACY_CONSTRUCTOR_CEILING = 0;
	/** Legacy program calls allowed: none. */
	private static final int LEGACY_PROGRAM_CEILING = 0;
	/** Shaders that are not {@code #version 450} allowed: none. */
	private static final int LEGACY_SHADER_CEILING = 0;
	/** Where the samples keep their shaders besides the sources. */
	private static final String RESOURCE_FOLDER = "src/resources";
	private static final List<String> SHADER_EXTENSIONS = List.of(".vert", ".frag", ".geom", ".comp", ".tesc", ".tese", ".glsl");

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

	/** A component of the render engine being built: {@code new ComponentRenderTexturedStaticMesh(}, whatever it is named after Render. */
	private static final Pattern RENDER_CONSTRUCTOR = Pattern.compile("(?<![\\w$])new\\s+Component\\w*Render\\w*\\s*\\(");
	/** {@code ResourceProgram.create(} or {@code ResourceProgram::create}. */
	private static final Pattern PROGRAM_CREATE = Pattern.compile("(?<![\\w$])ResourceProgram\\s*(?:\\.|::)\\s*create(?![\\w$])");
	/** {@code .use()} and {@code .sendAttribute...(} of a program (in a file that names a {@code ResourceProgram}). */
	private static final Pattern PROGRAM_CALLS = Pattern.compile("\\.\\s*(?:use\\s*\\(\\s*\\)|sendAttribute\\w*\\s*\\()");
	/** The same on a program reached through a getter, in a file that never names {@code ResourceProgram}. */
	private static final Pattern PROGRAM_CALLS_OF_GETTER = Pattern
			.compile("\\.get\\w*Program\\w*\\s*\\(\\s*\\)\\s*\\.\\s*(?:use\\s*\\(\\s*\\)|sendAttribute\\w*\\s*\\()");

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

	/**
	 * The arguments of a call, split at the commas that are neither inside a nested parenthesis, bracket nor brace.
	 * @param code the code, strings and comments already blanked
	 * @param open the index just after the opening parenthesis
	 * @return the arguments, trimmed (none for {@code ()})
	 */
	static List<String> arguments(final String code, final int open) {
		final List<String> arguments = new ArrayList<>();
		int depth = 0;
		int start = open;
		for (int i = open; i < code.length(); i++) {
			final char c = code.charAt(i);
			if (c == '(' || c == '[' || c == '{') {
				depth++;
			} else if (c == ')' || c == ']' || c == '}') {
				if (depth == 0) {
					final String last = code.substring(start, i).trim();
					if (!last.isEmpty() || !arguments.isEmpty()) {
						arguments.add(last);
					}
					return arguments;
				}
				depth--;
			} else if (c == ',' && depth == 0) {
				arguments.add(code.substring(start, i).trim());
				start = i + 1;
			}
		}
		return arguments;
	}

	/**
	 * The legacy render constructors of a source: a component of the render engine built with two arguments (the legacy pair of
	 * Uris), or with four whose legacy pair (the first two) is not {@code null}.
	 */
	static int legacyConstructors(final String body) {
		int count = 0;
		final Matcher matcher = FacadeRatchetTest.RENDER_CONSTRUCTOR.matcher(body);
		while (matcher.find()) {
			final List<String> arguments = FacadeRatchetTest.arguments(body, matcher.end());
			if (arguments.size() == 2 || arguments.size() == 4 && !("null".equals(arguments.get(0)) && "null".equals(arguments.get(1)))) {
				count++;
			}
		}
		return count;
	}

	/** The legacy program calls of a source (imports left out): {@code ResourceProgram.create}, then {@code use()} and {@code sendAttribute}. */
	static int legacyProgram(final String body) {
		int count = FacadeRatchetTest.count(FacadeRatchetTest.PROGRAM_CREATE, body);
		count += FacadeRatchetTest.count(FacadeRatchetTest.PROGRAM.matcher(body).find() ? FacadeRatchetTest.PROGRAM_CALLS
				: FacadeRatchetTest.PROGRAM_CALLS_OF_GETTER, body);
		return count;
	}

	/** The first line of a shader file is {@code #version 450}: the dialect of the render API's native programs. */
	static boolean isNativeShader(final String text) {
		final int end = text.indexOf('\n');
		return "#version 450".equals((end < 0 ? text : text.substring(0, end)).trim());
	}

	/** The shader files of the samples (sources and resources) whose first line is not {@code #version 450}, one count each. */
	private static Map<String, Integer> nonNativeShaders() throws IOException {
		final Map<String, Integer> found = new TreeMap<>();
		int shaders = 0;
		for (final String folder : List.of(FacadeRatchetTest.SOURCE_FOLDER, FacadeRatchetTest.RESOURCE_FOLDER)) {
			final Path root = Paths.get(folder);
			assertTrue(Files.isDirectory(root), "folder not found: " + root.toAbsolutePath());
			try (Stream<Path> walk = Files.walk(root)) {
				for (final Path file : walk.filter(path -> FacadeRatchetTest.SHADER_EXTENSIONS.stream().anyMatch(path.toString()::endsWith)).toList()) {
					shaders++;
					if (!FacadeRatchetTest.isNativeShader(Files.readString(file, StandardCharsets.UTF_8))) {
						found.merge(root.relativize(file).toString().replace('\\', '/'), 1, Integer::sum);
					}
				}
			}
		}
		assertTrue(shaders >= 12, "the scan must see the native shaders of the samples, saw " + shaders);
		return found;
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
		final Map<String, Integer> constructorUses = new TreeMap<>();
		final Map<String, Integer> programUses = new TreeMap<>();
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
				constructorUses.merge(relative, FacadeRatchetTest.legacyConstructors(body), Integer::sum);
				programUses.merge(relative, FacadeRatchetTest.legacyProgram(body), Integer::sum);
			}
		}
		final Map<String, Integer> shaderUses = FacadeRatchetTest.nonNativeShaders();
		assertTrue(files > 15, "the scan must see the whole module, saw " + files + " files");
		openGlUses.values().removeIf(count -> count == 0);
		glInteropUses.values().removeIf(count -> count == 0);
		hiddenUses.values().removeIf(count -> count == 0);
		constructorUses.values().removeIf(count -> count == 0);
		programUses.values().removeIf(count -> count == 0);
		final List<String> errors = new ArrayList<>();
		if (!staticImports.isEmpty()) {
			errors.add("static import of OpenGL or GlInterop (it hides the uses from the count; write OpenGL.x): " + staticImports);
		}
		FacadeRatchetTest.check("OpenGL.", FacadeRatchetTest.OPENGL_CEILING, openGlUses, errors);
		FacadeRatchetTest.check("GlInterop.", FacadeRatchetTest.GL_INTEROP_CEILING, glInteropUses, errors);
		FacadeRatchetTest.check("hidden legacy (backend3d imports, by-name uniforms, ResourceColored3DObject)", FacadeRatchetTest.HIDDEN_CEILING,
				hiddenUses, errors);
		FacadeRatchetTest.check("legacy render constructors (two Uris, or four with a legacy pair that is not null)",
				FacadeRatchetTest.LEGACY_CONSTRUCTOR_CEILING, constructorUses, errors);
		FacadeRatchetTest.check("legacy program calls (ResourceProgram.create, use(), sendAttribute)", FacadeRatchetTest.LEGACY_PROGRAM_CEILING,
				programUses, errors);
		FacadeRatchetTest.check("shaders whose first line is not '#version 450'", FacadeRatchetTest.LEGACY_SHADER_CEILING, shaderUses, errors);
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

	@Test
	void theLegacyRenderConstructorsAreFound() {
		final String source = "class A { void f() {"
				+ " e.add(new ComponentRenderTexturedStaticMesh(new Uri(\"DATA\", \"a.vert\"), new Uri(\"DATA\", \"a.frag\")));"
				+ " e.add(new ComponentRenderMeshPalette(\n v, f));"
				+ " e.add(new ComponentRenderColoredStaticMesh(null, null, new Uri(\"DATA\", \"n.vert\"), new Uri(\"DATA\", \"n.frag\")));"
				+ " e.add(new ComponentRenderTexturedMaterialsStaticMesh(legacyV, legacyF, nativeV, nativeF));"
				+ " e.add(new ComponentRenderTexturedMaterialsStaticMesh(null, legacyF, nativeV, nativeF));"
				+ " e.add(new ComponentRenderMeshWireframe(renderer)); e.add(new ComponentPosition(t, u)); } }";
		assertEquals(4, FacadeRatchetTest.legacyConstructors(FacadeRatchetTest.code(source)),
				"two Uris (twice) and two four-Uri calls with a legacy stage; not (null, null, ...), not one argument, not another component");
	}

	@Test
	void theLegacyProgramCallsAreFound() {
		final String source = "import org.atriasoft.gale.resource.ResourceProgram;\n"
				+ "class A { void f() { program = ResourceProgram.create(v, f); program.use(); program . use ( ); program.sendAttribute(1, 2);"
				+ " Function<Uri, Object> g = ResourceProgram::create; program.uniform(\"x\"); used.use(1); // ResourceProgram.create\n } }";
		final String code = FacadeRatchetTest.code(source);
		assertEquals(5, FacadeRatchetTest.legacyProgram(FacadeRatchetTest.IMPORT.matcher(code).replaceAll(" ")),
				"two create, two use() (a space before the parenthesis too), one sendAttribute; not uniform(name), use(1), a comment");
		assertEquals(2, FacadeRatchetTest.legacyProgram("class A { void f() { c.getProgram().use(); c.getRenderProgram ( ).sendAttribute(1, 2); other.use(); } }"),
				"the two calls on a program getter, in a file that names no ResourceProgram");
	}

	@Test
	void aShaderThatIsNotNativeIsFound() {
		assertTrue(FacadeRatchetTest.isNativeShader("#version 450\nvoid main() {}"));
		assertTrue(FacadeRatchetTest.isNativeShader("#version 450\r\nvoid main() {}"));
		assertTrue(FacadeRatchetTest.isNativeShader("#version 450"));
		assertFalse(FacadeRatchetTest.isNativeShader("#version 400 core\nvoid main() {}"));
		assertFalse(FacadeRatchetTest.isNativeShader("// native\n#version 450\nvoid main() {}"), "the version is the first line");
		assertFalse(FacadeRatchetTest.isNativeShader("#version 450 core\nvoid main() {}"));
		assertFalse(FacadeRatchetTest.isNativeShader(""));
	}
}
