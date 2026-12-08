package org.atriasoft.ege.components;

import org.atriasoft.ege.Component;
import org.atriasoft.ege.components.part.PositionningInterface;
import org.atriasoft.ege.components.part.RenderContext;
import org.atriasoft.etk.Uri;
import org.atriasoft.ege.render.MeshDrawer;
import org.atriasoft.loader3d.resources.MeshDraw;

/**
 * Flat-shaded terrain renderer: per-vertex RGBA color attribute, no texture,
 * no palette. Used for low-poly heightmap chunks built via
 * {@code ResourceMeshHeightMap.udateDataColor}.
 */
public class ComponentRenderMeshFlatColor extends ComponentRender {
	ComponentMesh mesh = null;

	PositionningInterface positionning = null;


	/**
	 * A flat-colour mesh drawn through gale's render API with a program: a native one, or one of the legacy dialect that the OpenGL
	 * device compiles as it is. Nothing is drawn while the device cannot draw the program (one warning).
	 * @param vertexShader the vertex stage
	 * @param fragmentShader the fragment stage
	 */
	public ComponentRenderMeshFlatColor(final Uri vertexShader, final Uri fragmentShader) {
		setApiProgram(vertexShader, fragmentShader);
	}

	@Override
	public void addFriendComponent(final Component component) {
		if (component instanceof ComponentMesh refTyped) {
			this.mesh = refTyped;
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
		if (drawer == null || this.mesh == null || this.mesh.getMesh() == null || this.positionning == null) {
			return;
		}
		final MeshDraw draw = this.mesh.getMesh().drawInfo();
		drawer.draw(context.getScene(), new MeshDrawer.Request().extras(drawExtras()).mesh(draw, true)
				.transform(this.positionning.getTransform().getOpenGLMatrix())
				.lights(nearestLights(context, this.positionning)));
	}

}
