package org.atriasoft.ege.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;

import javax.imageio.ImageIO;

import org.atriasoft.ege.components.part.RenderContext;
import org.atriasoft.ege.engines.EngineRender;
import org.atriasoft.ege.render.FacadeDepth;
import org.atriasoft.ege.render.MipTexture;
import org.atriasoft.etk.Uri;
import org.atriasoft.gale.backend3d.FacadeMode;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.backend3d.OpenGL.Flag;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.nil.NullDevice;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * What the render components own for the facade (lot R4.3c): the facade's texture and program are made at the first fallback to
 * the facade, not when the component is built (the render API has its own texture and program), and a texture component joining
 * a component of the scene is asked for at once.
 */
class ComponentRenderFacadeTest {
	private static final Uri LEGACY_VERTEX = new Uri("DATA", "legacy.vert");
	private static final Uri LEGACY_FRAGMENT = new Uri("DATA", "legacy.frag");

	private static Uri png(final Path folder, final String name) throws IOException {
		final Path file = folder.resolve(name);
		ImageIO.write(new BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB), "png", file.toFile());
		return new Uri("FILE", file.toString());
	}

	@Test
	void theFacadeTexturesAreMadeAtTheFirstFallback(@TempDir final Path folder) throws IOException {
		final ComponentTexture single = new ComponentTexture(ComponentRenderFacadeTest.png(folder, "a.png"));
		assertFalse(single.hasFacadeTexture(), "nothing is uploaded for the facade when the component is built");
		final ComponentTextures several = new ComponentTextures();
		several.setTexture("stone", ComponentRenderFacadeTest.png(folder, "b.png"));
		assertFalse(several.hasFacadeTexture("stone"));
		assertNotNull(several.getUri("stone"), "the render API has the file");
		several.unBindForRendering("stone");
		single.unBindForRendering();
		assertFalse(single.hasFacadeTexture(), "unbinding what was never bound makes nothing");
	}

	@Test
	void theTwoUriConstructorsMakeNoFacadeProgram() {
		final Uri vertex = ComponentRenderFacadeTest.LEGACY_VERTEX;
		final Uri fragment = ComponentRenderFacadeTest.LEGACY_FRAGMENT;
		assertNull(new ComponentRenderColoredStaticMesh(vertex, fragment).program);
		assertNull(new ComponentRenderMeshFlatColor(vertex, fragment).program);
		assertNull(new ComponentRenderMeshPalette(vertex, fragment).program);
		assertNull(new ComponentRenderTexturedStaticMesh(vertex, fragment).program);
		assertNull(new ComponentRenderTexturedMaterialsStaticMesh(vertex, fragment).program);
		assertNull(new ComponentRenderTexturedMaterialsStaticMeshs(vertex, fragment).program);
		assertNull(new ComponentRenderTexturedMaterialsDynamicMeshs(vertex, fragment).program);
	}

	@Test
	void aTextureComponentJoiningAComponentOfTheSceneIsAskedForAtOnce(@TempDir final Path folder) throws IOException {
		final NullDevice device = new NullDevice();
		final EngineRender engine = new EngineRender(null);
		final Uri single = ComponentRenderFacadeTest.png(folder, "single.png");
		final Uri first = ComponentRenderFacadeTest.png(folder, "first.png");
		final Uri second = ComponentRenderFacadeTest.png(folder, "second.png");
		final Uri nativeVertex = new Uri("DATA", "native.vert");
		final Uri nativeFragment = new Uri("DATA", "native.frag");
		final ComponentRenderTexturedStaticMesh oneMesh = new ComponentRenderTexturedStaticMesh(null, null, nativeVertex, nativeFragment);
		final ComponentRenderTexturedMaterialsStaticMeshs manyMeshes = new ComponentRenderTexturedMaterialsStaticMeshs(null, null, nativeVertex,
				nativeFragment);
		engine.componentAdd(oneMesh);
		engine.componentAdd(manyMeshes);
		oneMesh.addFriendComponent(new ComponentTexture(single));
		final ComponentTextures textures = new ComponentTextures();
		textures.setTexture("a", first);
		textures.setTexture("b", second);
		manyMeshes.addFriendComponent(textures);
		// the first renderAhead prepares them: nothing else asked for them
		try (Frame frame = device.beginFrame()) {
			engine.getSceneDraw().prepare(device, frame);
		}
		for (final Uri file : new Uri[] { single, first, second }) {
			final MipTexture texture = engine.getSceneDraw().mipTexture(file);
			assertNotNull(texture.texture(), file + " was prepared by the first renderAhead");
			assertFalse(texture.hasFailed());
		}
	}

	/**
	 * The render API cannot draw a component (no scene is prepared: a lamp before its palette or its mesh is sent): the facade
	 * draws it, with the depth test on whatever the view left, and the facade gets its state back.
	 */
	@Test
	void aFallbackDrawHasTheDepthTestOn() {
		final RenderApi before = FacadeMode.set(RenderApi.NONE);
		final boolean was = OpenGL.isEnabled(Flag.flag_depthTest);
		try {
			OpenGL.disable(Flag.flag_depthTest);
			final boolean[] inside = { false };
			ComponentRender.drawThroughFacade(() -> inside[0] = OpenGL.isEnabled(Flag.flag_depthTest));
			assertTrue(inside[0], "depth tested during the draw");
			assertFalse(OpenGL.isEnabled(Flag.flag_depthTest), "given back after it");
		} finally {
			OpenGL.disable(Flag.flag_depthTest);
			if (was) {
				OpenGL.enable(Flag.flag_depthTest);
			}
			FacadeMode.set(before);
		}
	}

	/** The seven components draw their fallback through {@code drawThroughFacade}, never by calling the facade's draw bare. */
	@Test
	void everyFallbackOfTheComponentsGoesThroughTheDepthTestedDoor() throws IOException {
		final Path folder = Path.of("src/main/org/atriasoft/ege/components");
		int calls = 0;
		try (java.util.stream.Stream<Path> files = java.nio.file.Files.list(folder)) {
			for (final Path file : (Iterable<Path>) files.filter(f -> f.getFileName().toString().startsWith("ComponentRender"))::iterator) {
				for (final String line : java.nio.file.Files.readAllLines(file)) {
					if (line.contains("renderThroughFacade(context)") && !line.contains("private void")) {
						assertTrue(line.contains("drawThroughFacade(() -> renderThroughFacade(context))"), file + ": " + line.trim());
						calls++;
					}
				}
			}
		}
		assertEquals(7, calls, "the seven render components");
	}
}
