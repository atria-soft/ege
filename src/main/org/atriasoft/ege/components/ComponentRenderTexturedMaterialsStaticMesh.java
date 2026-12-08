package org.atriasoft.ege.components;

import org.atriasoft.ege.Component;
import org.atriasoft.ege.components.part.PositionningInterface;
import org.atriasoft.ege.components.part.RenderContext;
import org.atriasoft.etk.Uri;
import org.atriasoft.ege.render.MaterialSets;
import org.atriasoft.ege.render.MeshDrawer;
import org.atriasoft.ege.render.MipTexture;
import org.atriasoft.ege.render.SceneDraw;
import org.atriasoft.loader3d.resources.MeshDraw;

public class ComponentRenderTexturedMaterialsStaticMesh extends ComponentRender {

	ComponentStaticMesh mesh = null;
	ComponentTexture texture = null;

	PositionningInterface positionning = null;

	private final MaterialSets sets = materialSets();
	private ComponentMaterial materialComponent = null;

	/**
	 * A textured mesh with a material drawn through gale's render API with a program: a native one, or one of the legacy dialect that the OpenGL
	 * device compiles as it is. Nothing is drawn while the device cannot draw the program (one warning).
	 * @param vertexShader the vertex stage
	 * @param fragmentShader the fragment stage
	 */
	public ComponentRenderTexturedMaterialsStaticMesh(final Uri vertexShader, final Uri fragmentShader) {
		setApiProgram(vertexShader, fragmentShader);
	}

	@Override
	public void addFriendComponent(final Component component) {
		if (component instanceof ComponentStaticMesh refTyped) {
			this.mesh = refTyped;
		}
		if (component instanceof ComponentTexture refTyped) {
			this.texture = refTyped;
			askTextures();
		}
		if (component instanceof ComponentMaterial refTyped) {
			this.materialComponent = refTyped;
		}
		if (component instanceof PositionningInterface refTyped) {
			this.positionning = refTyped;
		}
	}

	@Override
	protected void requestTextures(final SceneDraw scene) {
		if (this.texture != null) {
			scene.mipTexture(this.texture.getUri());
		}
	}

	@Override
	public void removeFriendComponent(final Component component) {
		// nothing to do.
	}

	@Override
	public void render(final RenderContext context) {
		final MeshDrawer drawer = apiDrawer(context);
		if (drawer == null || this.mesh == null || this.mesh.getMesh() == null || this.texture == null
				|| this.materialComponent == null || this.positionning == null) {
			return;
		}
		final SceneDraw scene = context.getScene();
		final MipTexture image = scene.mipTexture(this.texture.getUri());
		if (image.texture() == null) {
			return;
		}
		final MeshDraw draw = this.mesh.getMesh().drawInfo();
		this.sets.texture("in_textureBase", image.texture(), MipTexture.SAMPLER);
		this.sets.material(this.materialComponent.getMaterial());
		drawer.draw(scene, new MeshDrawer.Request().extras(drawExtras()).mesh(draw, false)
				.transform(this.positionning.getTransform().getOpenGLMatrix())
				.lights(nearestLights(context, this.positionning)).material(this.sets)
				.cull(image.cull()));
	}

}
