package org.atriasoft.ege.components;

import org.atriasoft.ege.Component;
import org.atriasoft.ege.components.part.PositionningInterface;
import org.atriasoft.ege.components.part.RenderContext;
import org.atriasoft.etk.Uri;
import org.atriasoft.ege.render.MaterialSets;
import org.atriasoft.ege.render.MeshDrawer;
import org.atriasoft.ege.render.SceneDraw;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.loader3d.resources.MeshDraw;

public class ComponentRenderMeshPalette extends ComponentRender {
	ComponentMesh mesh = null;
	ComponentTexturePalette texture = null;

	PositionningInterface positionning = null;
	/** The texture of the palette for the render API. */
	private final MaterialSets sets = materialSets();

	/**
	 * A palette mesh drawn through gale's render API with a program: a native one, or one of the legacy dialect that the OpenGL
	 * device compiles as it is. Nothing is drawn while the device cannot draw the program (one warning).
	 * @param vertexShader the vertex stage
	 * @param fragmentShader the fragment stage
	 */
	public ComponentRenderMeshPalette(final Uri vertexShader, final Uri fragmentShader) {
		setApiProgram(vertexShader, fragmentShader);
	}

	@Override
	public void addFriendComponent(final Component component) {
		if (component instanceof ComponentMesh refTyped) {
			this.mesh = refTyped;
		}
		if (component instanceof ComponentTexturePalette refTyped) {
			this.texture = refTyped;
		}
		if (component instanceof PositionningInterface refTyped) {
			this.positionning = refTyped;
		}
	}
	
	@Override
	public void removeFriendComponent(final Component component) {
		// nothing to do.
	}

	@Override
	public void render(final RenderContext context) {
		final MeshDrawer drawer = apiDrawer(context);
		if (drawer == null || this.mesh == null || this.texture == null || this.positionning == null) {
			return;
		}
		final GpuTexture palette = this.texture.getGpuTexture();
		if (palette == null) {
			return;
		}
		if (this.mesh.getMesh() == null) {
			return;
		}
		final MeshDraw draw = this.mesh.getMesh().drawInfo();
		this.sets.texture("in_textureBase", palette, this.texture.getSamplerDesc());
		final SceneDraw scene = context.getScene();
		drawer.draw(scene, new MeshDrawer.Request().extras(drawExtras()).mesh(draw, true)
				.transform(this.positionning.getTransform().getOpenGLMatrix())
				.lights(nearestLights(context, this.positionning)).material(this.sets));
	}

}
