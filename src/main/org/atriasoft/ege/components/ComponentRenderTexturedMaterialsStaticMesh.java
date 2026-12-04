package org.atriasoft.ege.components;

import org.atriasoft.ege.Component;
import org.atriasoft.ege.components.part.LightRender;
import org.atriasoft.ege.components.part.MaterialRender;
import org.atriasoft.ege.components.part.PositionningInterface;
import org.atriasoft.ege.components.part.RenderContext;
import org.atriasoft.ege.components.part.ShadowRender;
import org.atriasoft.ege.components.part.TransformRender;
import org.atriasoft.ege.shader.ShaderAssembler;
import org.atriasoft.etk.Uri;
import org.atriasoft.ege.render.MaterialSets;
import org.atriasoft.ege.render.MeshDrawer;
import org.atriasoft.ege.render.MipTexture;
import org.atriasoft.ege.render.SceneDraw;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.resource.ResourceProgram;
import org.atriasoft.loader3d.resources.MeshDraw;

public class ComponentRenderTexturedMaterialsStaticMesh extends ComponentRender {

	ComponentStaticMesh mesh = null;
	ResourceProgram program = null;
	ComponentTexture texture = null;

	LightRender renderLight = null;
	MaterialRender renderMaterial = null;
	TransformRender renderTransform = null;
	ShadowRender renderShadow = null;
	private boolean lightInitialized = false;
	private boolean shadowInitialized = false;

	private Uri legacyVertex;
	private Uri legacyFragment;
	private final MaterialSets sets = new MaterialSets();
	private ComponentMaterial materialComponent = null;

	/**
	 * A textured mesh with a material drawn with a legacy program: through the render API when the program can, through the facade
	 * otherwise.
	 * @param vertexShader the vertex stage
	 * @param fragmentShader the fragment stage
	 */
	public ComponentRenderTexturedMaterialsStaticMesh(final Uri vertexShader, final Uri fragmentShader) {
		this.renderTransform = new TransformRender();
		this.renderMaterial = new MaterialRender();
		this.legacyVertex = vertexShader;
		this.legacyFragment = fragmentShader;
		setApiProgram(vertexShader, fragmentShader);
		ensureFacade();
	}

	/**
	 * A textured mesh with a material drawn with a native program through the render API; the legacy stages are the fallback.
	 * @param legacyVertex the legacy vertex stage (null for none)
	 * @param legacyFragment the legacy fragment stage
	 * @param nativeVertex the native vertex stage
	 * @param nativeFragment the native fragment stage
	 */
	public ComponentRenderTexturedMaterialsStaticMesh(final Uri legacyVertex, final Uri legacyFragment, final Uri nativeVertex,
			final Uri nativeFragment) {
		this.renderTransform = new TransformRender();
		this.renderMaterial = new MaterialRender();
		this.legacyVertex = legacyVertex;
		this.legacyFragment = legacyFragment;
		setApiProgram(nativeVertex, nativeFragment);
	}

	private boolean ensureFacade() {
		if (this.program == null && this.legacyVertex != null) {
			this.program = ShaderAssembler.program(this.legacyVertex, this.legacyFragment);
			if (this.program != null) {
				this.renderTransform.init(this.program);
				this.renderMaterial.init(this.program);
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
		if (component instanceof ComponentMaterial refTyped) {
			this.renderMaterial.setMaterial(refTyped);
			this.materialComponent = refTyped;
		}
		if (component instanceof PositionningInterface refTyped) {
			this.renderTransform.setPositionning(refTyped);
			if (this.renderLight != null) {
				this.renderLight.setPositionning(refTyped);
			}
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
		if (!renderThroughApi(context) && facadeUsable("ComponentRenderTexturedMaterialsStaticMesh")) {
			renderThroughFacade(context);
		}
	}

	/** The mesh through gale's render API; false when the facade has to draw it. */
	private boolean renderThroughApi(final RenderContext context) {
		final MeshDrawer drawer = apiDrawer(context);
		if (drawer == null || this.mesh == null || this.mesh.getMesh() == null || this.texture == null
				|| this.materialComponent == null || this.renderTransform.getPositionning() == null) {
			return false;
		}
		final SceneDraw scene = context.getScene();
		final MipTexture image = scene.mipTexture(this.texture.getUri());
		if (image.texture() == null) {
			return false;
		}
		final MeshDraw draw = this.mesh.getMesh().drawInfo();
		this.sets.texture("in_textureBase", image.texture(), MipTexture.SAMPLER);
		this.sets.material(this.materialComponent.getMaterial());
		return drawer.draw(scene, new MeshDrawer.Request().mesh(draw, false)
				.transform(this.renderTransform.getPositionning().getTransform().getOpenGLMatrix())
				.lights(nearestLights(context, this.renderTransform.getPositionning())).material(this.sets)
				.cull(image.hasAlpha() ? CullMode.NONE : CullMode.BACK));
	}

	/** The mesh through the facade (the legacy path, kept until R4.6). */
	@Deprecated
	private void renderThroughFacade(final RenderContext context) {
		if (!ensureFacade()) {
			warnNoFallback("ComponentRenderTexturedMaterialsStaticMesh");
			return;
		}
		// Lazy init of LightRender on first render
		if (!this.lightInitialized && context.getEngineLight() != null && this.program != null) {
			this.renderLight = new LightRender();
			this.renderLight.init(this.program);
			if (this.renderTransform.getPositionning() != null) {
				this.renderLight.setPositionning(this.renderTransform.getPositionning());
			}
			this.lightInitialized = true;
		}
		// Lazy init of ShadowRender on first render
		if (!this.shadowInitialized && context.getEngineShadow() != null && this.program != null) {
			this.renderShadow = new ShadowRender();
			this.renderShadow.init(this.program);
			this.shadowInitialized = true;
		}
		// Select the program:
		this.program.use();
		// Bind all the element for the rendering:
		this.mesh.bindForRendering();
		this.texture.bindForRendering();
		this.renderMaterial.bindForRendering(this.program);
		if (this.renderLight != null) {
			this.renderLight.bindForRendering(this.program, context.getEngineLight());
		}
		if (this.renderShadow != null) {
			this.renderShadow.bindForRendering(this.program, context.getEngineShadow());
		}
		this.renderTransform.bindForRendering(this.program);
		// update of flags is done asynchronously ==> need update before drawing...
		flushFacadeFlags();
		// Request the draw all the elements:
		this.mesh.render();
		// remove all element to render:
		this.renderTransform.unBindForRendering();
		if (this.renderShadow != null) {
			this.renderShadow.unBindForRendering();
		}
		if (this.renderLight != null) {
			this.renderLight.unBindForRendering();
		}
		this.renderMaterial.unBindForRendering();
		this.texture.unBindForRendering();
		this.mesh.unBindForRendering();
		// Disable program:
		this.program.unUse();
	}
}
