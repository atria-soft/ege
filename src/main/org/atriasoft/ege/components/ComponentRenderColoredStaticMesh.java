
package org.atriasoft.ege.components;

import org.atriasoft.ege.Component;
import org.atriasoft.ege.components.part.PositionningInterface;
import org.atriasoft.ege.components.part.RenderContext;
import org.atriasoft.ege.components.part.TransformRender;
import org.atriasoft.etk.Uri;
import org.atriasoft.ege.render.MeshDrawer;
import org.atriasoft.gale.resource.ResourceProgram;
import org.atriasoft.loader3d.resources.MeshDraw;

public class ComponentRenderColoredStaticMesh extends ComponentRender {
	ComponentStaticMesh mesh = null;
	ResourceProgram program = null;
	TransformRender renderTransform = null;
	
	/** The legacy stages the facade draws with, made when it first does (null for a component that has none). */
	private Uri legacyVertex;
	private Uri legacyFragment;

	/**
	 * A coloured mesh drawn with a legacy program: through the render API when the program can, through the facade otherwise.
	 * @param vertexShader the vertex stage
	 * @param fragmentShader the fragment stage
	 */
	public ComponentRenderColoredStaticMesh(final Uri vertexShader, final Uri fragmentShader) {
		this.renderTransform = new TransformRender();
		this.legacyVertex = vertexShader;
		this.legacyFragment = fragmentShader;
		setApiProgram(vertexShader, fragmentShader);
	}

	/**
	 * A coloured mesh drawn with a native program through the render API; the legacy stages are the fallback.
	 * @param legacyVertex the legacy vertex stage (null for none)
	 * @param legacyFragment the legacy fragment stage
	 * @param nativeVertex the native vertex stage
	 * @param nativeFragment the native fragment stage
	 */
	public ComponentRenderColoredStaticMesh(final Uri legacyVertex, final Uri legacyFragment, final Uri nativeVertex, final Uri nativeFragment) {
		this.renderTransform = new TransformRender();
		this.legacyVertex = legacyVertex;
		this.legacyFragment = legacyFragment;
		setApiProgram(nativeVertex, nativeFragment);
	}

	private boolean ensureFacade() {
		if (this.program == null && this.legacyVertex != null) {
			this.program = ResourceProgram.create(this.legacyVertex, this.legacyFragment);
			if (this.program != null) {
				this.renderTransform.init(this.program);
			}
		}
		return this.program != null;
	}
	
	@Override
	public void addFriendComponent(final Component component) {
		if (component instanceof ComponentStaticMesh refTyped) {
			this.mesh = refTyped;
		}
			if (component instanceof PositionningInterface refTyped) {
			this.renderTransform.setPositionning(refTyped);
		}
	}
	
	@Override
	public void removeFriendComponent(final Component component) {
		// nothing to do.
	}
	
	@Override
	public void render(final RenderContext context) {
		if (!renderThroughApi(context) && facadeUsable("ComponentRenderColoredStaticMesh")) {
			drawThroughFacade(() -> renderThroughFacade(context));
		}
	}

	/** The mesh through gale's render API; false when the facade has to draw it. */
	private boolean renderThroughApi(final RenderContext context) {
		final MeshDrawer drawer = apiDrawer(context);
		if (drawer == null || this.mesh == null || this.mesh.getMesh() == null || this.renderTransform.getPositionning() == null) {
			return false;
		}
		final MeshDraw draw = this.mesh.getMesh().drawInfo();
		return drawer.draw(context.getScene(), new MeshDrawer.Request().extras(drawExtras()).mesh(draw, false)
				.transform(this.renderTransform.getPositionning().getTransform().getOpenGLMatrix()));
	}

	/** The mesh through the facade (the legacy path, kept until R4.6). */
	@Deprecated
	private void renderThroughFacade(final RenderContext context) {
		if (!ensureFacade()) {
			warnNoFallback("ComponentRenderColoredStaticMesh");
			return;
		}
		// Select the program:
		this.program.use();
		// Bind all the element for the rendering:
		this.renderTransform.bindForRendering(this.program);
		this.mesh.bindForRendering();
		// update of flags is done asyncronously ==> need update befor drawing...
		flushFacadeFlags();
		// Request the draw od the elements:
		this.mesh.render();
		// remove all element to render:
		this.renderTransform.unBindForRendering();
		this.mesh.unBindForRendering();
		// Disable program:
		this.program.unUse();
	}
}
