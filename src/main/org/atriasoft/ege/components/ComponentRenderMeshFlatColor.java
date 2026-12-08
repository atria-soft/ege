package org.atriasoft.ege.components;

import org.atriasoft.ege.Component;
import org.atriasoft.ege.components.part.LightRender;
import org.atriasoft.ege.components.part.PositionningInterface;
import org.atriasoft.ege.components.part.RenderContext;
import org.atriasoft.ege.components.part.ShadowRender;
import org.atriasoft.ege.components.part.TransformRender;
import org.atriasoft.etk.Uri;
import org.atriasoft.ege.render.MeshDrawer;
import org.atriasoft.gale.resource.ResourceProgram;
import org.atriasoft.loader3d.resources.MeshDraw;

/**
 * Flat-shaded terrain renderer: per-vertex RGBA color attribute, no texture,
 * no palette. Used for low-poly heightmap chunks built via
 * {@code ResourceMeshHeightMap.udateDataColor}.
 */
public class ComponentRenderMeshFlatColor extends ComponentRender {
	ComponentMesh mesh = null;
	ResourceProgram program = null;

	LightRender renderLight = null;
	TransformRender renderTransform = null;
	ShadowRender renderShadow = null;
	private boolean lightInitialized = false;
	private boolean shadowInitialized = false;

	/** The legacy stages the facade draws with, made when it first does (null for a component that has none). */
	private Uri legacyVertex;
	private Uri legacyFragment;

	/**
	 * A flat-colour mesh drawn with a legacy program: through the render API when the program can, through the facade otherwise.
	 * @param vertexShader the vertex stage
	 * @param fragmentShader the fragment stage
	 */
	public ComponentRenderMeshFlatColor(final Uri vertexShader, final Uri fragmentShader) {
		this.renderTransform = new TransformRender();
		this.legacyVertex = vertexShader;
		this.legacyFragment = fragmentShader;
		setApiProgram(vertexShader, fragmentShader);
	}

	/**
	 * A flat-colour mesh drawn with a native program through the render API; the legacy stages are the fallback.
	 * @param legacyVertex the legacy vertex stage (null for none)
	 * @param legacyFragment the legacy fragment stage
	 * @param nativeVertex the native vertex stage
	 * @param nativeFragment the native fragment stage
	 */
	public ComponentRenderMeshFlatColor(final Uri legacyVertex, final Uri legacyFragment, final Uri nativeVertex, final Uri nativeFragment) {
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
		if (component instanceof ComponentMesh refTyped) {
			this.mesh = refTyped;
		}
		if (component instanceof PositionningInterface refTyped) {
			this.renderTransform.setPositionning(refTyped);
			if (this.renderLight != null) {
				this.renderLight.setPositionning(refTyped);
			}
		}
	}

	@Override
	public void removeFriendComponent(final Component component) {
		// nothing to do.
	}

	@Override
	public void render(final RenderContext context) {
		if (!renderThroughApi(context) && facadeUsable("ComponentRenderMeshFlatColor")) {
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
		return drawer.draw(context.getScene(), new MeshDrawer.Request().extras(drawExtras()).mesh(draw, true)
				.transform(this.renderTransform.getPositionning().getTransform().getOpenGLMatrix())
				.lights(nearestLights(context, this.renderTransform.getPositionning())));
	}

	/** The mesh through the facade (the legacy path, kept until R4.6). */
	@Deprecated
	private void renderThroughFacade(final RenderContext context) {
		if (!ensureFacade() || this.mesh == null) {
			// Shader not loaded, or no mesh component on the entity (yet): nothing to draw.
			return;
		}
		if (!this.lightInitialized && context.getEngineLight() != null) {
			this.renderLight = new LightRender();
			this.renderLight.init(this.program);
			if (this.renderTransform.getPositionning() != null) {
				this.renderLight.setPositionning(this.renderTransform.getPositionning());
			}
			this.lightInitialized = true;
		}
		if (!this.shadowInitialized && context.getEngineShadow() != null) {
			this.renderShadow = new ShadowRender();
			this.renderShadow.init(this.program);
			this.shadowInitialized = true;
		}
		this.program.use();
		this.mesh.bindForRendering();
		if (this.renderLight != null) {
			this.renderLight.bindForRendering(this.program, context.getEngineLight());
		}
		if (this.renderShadow != null) {
			this.renderShadow.bindForRendering(this.program, context.getEngineShadow());
		}
		this.renderTransform.bindForRendering(this.program);
		flushFacadeFlags();
		this.mesh.renderArrays();
		this.renderTransform.unBindForRendering();
		if (this.renderShadow != null) {
			this.renderShadow.unBindForRendering();
		}
		if (this.renderLight != null) {
			this.renderLight.unBindForRendering();
		}
		this.mesh.unBindForRendering();
		this.program.unUse();
	}
}
