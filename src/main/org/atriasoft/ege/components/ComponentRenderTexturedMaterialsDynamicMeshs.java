package org.atriasoft.ege.components;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.atriasoft.ege.Component;
import org.atriasoft.ege.components.part.PositionningInterface;
import org.atriasoft.ege.components.part.RenderContext;
import org.atriasoft.etk.Uri;
import org.atriasoft.ege.render.MaterialSets;
import org.atriasoft.ege.render.MeshDrawer;
import org.atriasoft.ege.render.MipTexture;
import org.atriasoft.ege.render.SceneDraw;
import org.atriasoft.loader3d.resources.MeshDraw;
import org.atriasoft.loader3d.resources.ResourceStaticMesh;

public class ComponentRenderTexturedMaterialsDynamicMeshs extends ComponentRender {
	ComponentDynamicMeshs meshs = null;
	ComponentTextures textures = null;
	ComponentPosition position = null;

	PositionningInterface positionning = null;

	private ComponentMaterials materialsComponent = null;
	/** The set 1 of each key (its texture and its material). */
	private final Map<String, MaterialSets> sets = new HashMap<>();

	/**
	 * Meshes drawn through gale's render API with a program: a native one, or one of the legacy dialect that the OpenGL
	 * device compiles as it is. Nothing is drawn while the device cannot draw the program (one warning).
	 * @param vertexShader the vertex stage
	 * @param fragmentShader the fragment stage
	 */
	public ComponentRenderTexturedMaterialsDynamicMeshs(final Uri vertexShader, final Uri fragmentShader) {
		setApiProgram(vertexShader, fragmentShader);
	}

	@Override
	public void addFriendComponent(final Component component) {
		if (component instanceof ComponentDynamicMeshs refTyped) {
			this.meshs = refTyped;
		}
		if (component instanceof ComponentTextures refTyped) {
			this.textures = refTyped;
			askTextures();
		}
		if (component instanceof ComponentMaterials refTyped) {
			this.materialsComponent = refTyped;
		}
		if (component instanceof PositionningInterface refTyped) {
			this.positionning = refTyped;
		}
	}
	@Override
	protected void requestTextures(final SceneDraw scene) {
		if (this.textures != null) {
			for (final Uri file : this.textures.getUris()) {
				scene.mipTexture(file);
			}
		}
	}

	@Override
	public void removeFriendComponent(final Component component) {
		// nothing to do.
	}

	@Override
	public void render(final RenderContext context) {
		final MeshDrawer drawer = apiDrawer(context);
		if (drawer == null || this.meshs == null || this.textures == null || this.materialsComponent == null
				|| this.positionning == null) {
			return;
		}
		final SceneDraw scene = context.getScene();
		final Set<String> keys = this.meshs.getKeys();
		final List<MeshDrawer.Request> requests = new ArrayList<>();
		// every texture is asked for before one is found missing: they are made together by the next renderAhead
		boolean ready = true;
		for (final String key : keys) {
			final Uri file = this.textures.getUri(key);
			if (file == null || this.meshs.getMesh(key) == null) {
				return;
			}
			ready &= scene.mipTexture(file).texture() != null;
		}
		if (!ready) {
			return;
		}
		for (final String key : keys) {
			final ResourceStaticMesh mesh = this.meshs.getMesh(key);
			final MipTexture image = scene.mipTexture(this.textures.getUri(key));
			final MeshDraw draw = mesh.drawInfo();
			if (draw == null) {
				return;
			}
			final MaterialSets set = this.sets.computeIfAbsent(key, name -> materialSets());
			set.texture("in_textureBase", image.texture(), MipTexture.SAMPLER);
			set.material(this.materialsComponent.getMaterial(key));
			requests.add(new MeshDrawer.Request().extras(drawExtras()).mesh(draw, false)
					.transform(this.positionning.getTransform().getOpenGLMatrix())
					.lights(nearestLights(context, this.positionning)).material(set)
					.cull(image.cull()));
		}
		if (!drawer.canDrawAll(scene, requests)) {
			return;
		}
		for (final MeshDrawer.Request request : requests) {
			drawer.draw(scene, request);
		}
		return;
	}

}

