package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.ege.Material;
import org.atriasoft.ege.camera.Camera;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.RenderTarget;
import org.atriasoft.gale.render.RenderTargetDesc;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.VertexInput;
import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.gale.render.shader.ViewScene;
import org.atriasoft.loader3d.resources.MeshDraw;
import org.junit.jupiter.api.Test;

/**
 * The set 1 of a material on the null device: the block of the material follows the version of the {@link Material}, and the
 * set of a legacy receiver follows the shadow maps of the view it is drawn in, a few of them kept.
 */
class MaterialSetsTest {
	@Test
	void theBlockIsMadeAgainOnlyWhenTheVersionOfTheMaterialChanges() {
		final NullDevice device = MeshDrawerTest.device(MeshDrawerTest.litProgram("in_textureBase"));
		final MeshDrawer drawer = new MeshDrawer(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT);
		final MaterialSets sets = new MaterialSets();
		sets.texture("in_textureBase", MeshDrawerTest.texture(device, "base"), SamplerDesc.LINEAR_MIPMAP_REPEAT);
		final Material material = new Material();
		sets.material(material);
		final MeshDraw mesh = MeshDrawerTest.mesh(device, false);
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 64, 64))) {
			final SceneDraw scene = MeshDrawerTest.scene(device, frame, pass);
			for (int i = 0; i < 5; i++) {
				assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).material(sets)));
			}
			assertEquals(1, sets.setBuilds(), "the same version, the same block and set");
			final long before = material.getVersion();
			material.setDiffuseFactor(new Vector3f(0.25f, 0.5f, 0.75f));
			assertNotEquals(before, material.getVersion(), "each setter takes a new stamp");
			assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).material(sets)));
			assertEquals(2, sets.setBuilds());
			assertEquals(0.75f, sets.blockValue(drawer.program(), "in_material.diffuseFactor", 2));
			// a material that looks the same is another material: its stamp is its own
			final Material twin = new Material();
			assertNotEquals(new Material().getVersion(), twin.getVersion());
			sets.material(twin);
			assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).material(sets)));
			assertEquals(3, sets.setBuilds());
		}
		// no material given: the default one is the same object every time (nothing is made per draw)
		final MaterialSets none = new MaterialSets();
		assertSame(none.material(), none.material());
	}

	/** A receiver of the legacy dialect: its shadow maps are in its set 1, with its texture and the block of the material. */
	private static ProgramReflection legacyReceiver() {
		final ProgramReflection lit = MeshDrawerTest.litProgram("in_textureBase");
		final SetLayout material = lit.set(1);
		final List<BindingLayout> bindings = new ArrayList<>(material.bindings());
		bindings.add(BindingLayout.textures(2, "in_shadowMap", ViewScene.SHADOW_MAPS, TextureKind.TEXTURE_2D, true, 2));
		final BlockLayout push = lit.pushConstants();
		return new ProgramReflection(ShaderDialect.NATIVE, List.of(new VertexInput("in_position", 0, UniformType.VEC3),
				new VertexInput("in_textureCoords", 1, UniformType.VEC2), new VertexInput("in_normal", 2, UniformType.VEC3)),
				List.of(ViewScene.set0(), new SetLayout(1, bindings), lit.set(2)), push);
	}

	private static ViewSet0.Shadows shadows(final GpuTexture map) {
		return new ViewSet0.Shadows(1, 1, 1, List.of(Matrix4f.IDENTITY), new float[] { 50f }, List.of(map));
	}

	@Test
	void theSetOfALegacyReceiverIsKeptPerShadowMapOfTheViewsItIsDrawnIn() {
		final NullDevice device = MeshDrawerTest.device(MaterialSetsTest.legacyReceiver());
		final MeshDrawer drawer = new MeshDrawer(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT);
		final MaterialSets sets = new MaterialSets();
		sets.texture("in_textureBase", MeshDrawerTest.texture(device, "base"), SamplerDesc.LINEAR_MIPMAP_REPEAT);
		sets.material(new Material());
		final MeshDraw mesh = MeshDrawerTest.mesh(device, false);
		final GpuTexture mainMap = RenderTarget.create(device, new RenderTargetDesc("map.main", 16, 16, List.of(), TextureFormat.DEPTH24, 1)).depth();
		final GpuTexture insetMap = RenderTarget.create(device, new RenderTargetDesc("map.inset", 16, 16, List.of(), TextureFormat.DEPTH24, 1)).depth();
		final SceneView view = new SceneView("main", new Camera(), Matrix4f.createMatrixPerspective(1.2f, 1.5f, 0.5f, 400f), null);
		try (Frame frame = device.beginFrame()) {
			final SceneDraw scene = new SceneDraw();
			scene.prepare(device, frame);
			// the view and an inset alternate, each with its own maps, as dementia's insets swap them
			for (int round = 0; round < 6; round++) {
				for (final GpuTexture map : new GpuTexture[] { mainMap, insetMap }) {
					try (ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 64, 64))) {
						scene.beginWith(pass, view, MaterialSetsTest.shadows(map));
						assertTrue(drawer.draw(scene, new MeshDrawer.Request().mesh(mesh, false).material(sets)));
						scene.end();
					}
				}
			}
		}
		assertEquals(12, device.drawCalls());
		assertEquals(2, sets.setBuilds(), "one set per shadow map, not one per draw");
	}
}
