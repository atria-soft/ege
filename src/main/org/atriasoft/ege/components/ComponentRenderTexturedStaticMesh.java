package org.atriasoft.ege.components;

import org.atriasoft.ege.Component;
import org.atriasoft.ege.components.part.PositionningInterface;
import org.atriasoft.ege.components.part.RenderContext;
import org.atriasoft.ege.components.part.TransformRender;
import org.atriasoft.etk.Uri;
import org.atriasoft.ege.render.MaterialSets;
import org.atriasoft.ege.render.MeshDrawer;
import org.atriasoft.ege.render.MipTexture;
import org.atriasoft.ege.render.SceneDraw;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.resource.ResourceProgram;
import org.atriasoft.loader3d.resources.MeshDraw;

public class ComponentRenderTexturedStaticMesh extends ComponentRender {
	ComponentStaticMesh mesh = null;
	private final ComponentPhysics playerPhysics = null;
	ComponentPosition position = null;
	ResourceProgram program = null;
	ComponentTexture texture = null;
	
	TransformRender renderTransform = null;
	
	private Uri legacyVertex;
	private Uri legacyFragment;
	private final MaterialSets sets = new MaterialSets();

	/**
	 * A textured mesh drawn with a legacy program: through the render API when the program can, through the facade otherwise.
	 * @param vertexShader the vertex stage
	 * @param fragmentShader the fragment stage
	 */
	public ComponentRenderTexturedStaticMesh(final Uri vertexShader, final Uri fragmentShader) {
		this.renderTransform = new TransformRender();
		this.legacyVertex = vertexShader;
		this.legacyFragment = fragmentShader;
		setApiProgram(vertexShader, fragmentShader);
		ensureFacade();
	}

	/**
	 * A textured mesh drawn with a native program through the render API; the legacy stages are the fallback.
	 * @param legacyVertex the legacy vertex stage (null for none)
	 * @param legacyFragment the legacy fragment stage
	 * @param nativeVertex the native vertex stage
	 * @param nativeFragment the native fragment stage
	 */
	public ComponentRenderTexturedStaticMesh(final Uri legacyVertex, final Uri legacyFragment, final Uri nativeVertex, final Uri nativeFragment) {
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
		if (component instanceof ComponentTexture refTyped) {
			this.texture = refTyped;
			askTextures();
		}
		if (component instanceof PositionningInterface refTyped) {
			this.renderTransform.setPositionning(refTyped);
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
		if (!renderThroughApi(context) && facadeUsable("ComponentRenderTexturedStaticMesh")) {
			renderThroughFacade(context);
		}
	}

	/** The mesh through gale's render API; false when the facade has to draw it. */
	private boolean renderThroughApi(final RenderContext context) {
		final MeshDrawer drawer = apiDrawer(context);
		if (drawer == null || this.mesh == null || this.mesh.getMesh() == null || this.texture == null
				|| this.renderTransform.getPositionning() == null) {
			return false;
		}
		final SceneDraw scene = context.getScene();
		final MipTexture image = scene.mipTexture(this.texture.getUri());
		if (image.texture() == null) {
			return false;
		}
		final MeshDraw draw = this.mesh.getMesh().drawInfo();
		this.sets.texture("in_textureBase", image.texture(), MipTexture.SAMPLER);
		return drawer.draw(scene, new MeshDrawer.Request().mesh(draw, false)
				.transform(this.renderTransform.getPositionning().getTransform().getOpenGLMatrix()).material(this.sets)
				.cull(image.hasAlpha() ? CullMode.NONE : CullMode.BACK));
	}

	/** The mesh through the facade (the legacy path, kept until R4.6). */
	@Deprecated
	private void renderThroughFacade(final RenderContext context) {
		if (!ensureFacade()) {
			warnNoFallback("ComponentRenderTexturedStaticMesh");
			return;
		}
		// Select the program:
		this.program.use();
		// Bind all the element for the rendering:
		this.mesh.bindForRendering();
		this.texture.bindForRendering();
		this.renderTransform.bindForRendering(this.program);	
		// update of flags is done asynchronously ==> need update before drawing...
		flushFacadeFlags();
		// Request the draw all the elements:
		this.mesh.render();
		// remove all element to render:
		this.renderTransform.unBindForRendering();
		this.texture.unBindForRendering();
		this.mesh.unBindForRendering();
		this.program.unUse();
	}
}
