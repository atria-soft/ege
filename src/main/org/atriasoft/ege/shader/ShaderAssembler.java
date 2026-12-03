package org.atriasoft.ege.shader;

import java.util.function.Function;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.backend3d.OpenGL.ShaderType;
import org.atriasoft.gale.render.shader.ShaderIncludes;
import org.atriasoft.gale.resource.ResourceProgram;
import org.atriasoft.gale.resource.ShaderText;

/**
 * Include mechanism for the GLSL sources of ege: a thin layer over gale's {@link ShaderIncludes}, which holds the
 * mechanism since lot R2.2 of the render API.
 * <p>
 * What stays here is the default library: a line {@code #include "shadow/csm.glsl"} (no {@code lib:} prefix) is read
 * from ege's data ({@code DATA:shadow/csm.glsl} of the library {@code ege}), as before; {@code #include
 * "gale:view_scene.glsl"} names its library. See {@link ShaderIncludes} for the directive, the {@code #line}
 * directives, the cache and the reload of {@link ShaderText}.
 */
public final class ShaderAssembler {
	private static final String LIBRARY = "ege";

	private ShaderAssembler() {
	}

	/**
	 * Replace the {@code #include "name"} lines of {@code source}, recursively.
	 *
	 * @param source the shader text
	 * @param resolver gives the text of an included file by its name, {@code null} when it does not exist
	 * @return the text without any directive
	 * @throws IllegalArgumentException on a directive that is malformed, a file not found, or a cycle
	 */
	public static String expand(final String source, final Function<String, String> resolver) {
		return ShaderIncludes.expand(source, resolver);
	}

	/**
	 * The assembled text of the shader {@code uri} (an include without {@code lib:} names a file of ege's data),
	 * cached per source Uri until {@link #invalidate()}.
	 *
	 * @throws IllegalArgumentException when the shader or an included file is not found, or an include is malformed;
	 *         the message names the shader
	 */
	public static String assemble(final Uri uri) {
		return ShaderIncludes.assemble(uri, LIBRARY);
	}

	/** Forget every cached text: the next {@link #assemble(Uri)} reads the files again. */
	public static void invalidate() {
		ShaderIncludes.invalidate();
	}

	/**
	 * The shader {@code uri} as a gale {@link ShaderText}: the first text comes from the cache, each reload of
	 * the resource assembles it again from the files (and refreshes the cache).
	 *
	 * @throws IllegalArgumentException as {@link #assemble(Uri)}
	 */
	public static ShaderText shader(final Uri uri, final ShaderType type) {
		return ShaderIncludes.shader(uri, type, LIBRARY);
	}

	/**
	 * The program of a vertex and a fragment shader, assembled.
	 *
	 * @throws IllegalArgumentException when a shader cannot be assembled; the message names its Uri
	 */
	public static ResourceProgram program(final Uri vertexShader, final Uri fragmentShader) {
		return ShaderIncludes.program(vertexShader, fragmentShader, LIBRARY);
	}
}
