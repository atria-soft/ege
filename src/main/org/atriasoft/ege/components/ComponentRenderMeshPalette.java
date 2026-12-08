package org.atriasoft.ege.components;

import org.atriasoft.ege.Component;
import org.atriasoft.ege.components.part.LightRender;
import org.atriasoft.ege.components.part.PositionningInterface;
import org.atriasoft.ege.components.part.RenderContext;
import org.atriasoft.ege.components.part.ShadowRender;
import org.atriasoft.ege.components.part.TransformRender;
import org.atriasoft.ege.shader.ShaderAssembler;
import org.atriasoft.etk.Uri;
import org.atriasoft.ege.render.MaterialSets;
import org.atriasoft.ege.render.MeshDrawer;
import org.atriasoft.ege.render.SceneDraw;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.resource.ResourceProgram;
import org.atriasoft.loader3d.resources.MeshDraw;

public class ComponentRenderMeshPalette extends ComponentRender {
	ComponentMesh mesh = null;
	ResourceProgram program = null;
	ComponentTexturePalette texture = null;

	LightRender renderLight = null;
	TransformRender renderTransform = null;
	ShadowRender renderShadow = null;
	private boolean lightInitialized = false;
	private boolean shadowInitialized = false;
	/** The legacy stages the facade draws with, made when it first does (null for a component that has none). */
	private Uri legacyVertex;
	private Uri legacyFragment;
	/** The texture of the palette for the render API. */
	private final MaterialSets sets = materialSets();

	/**
	 * A palette mesh drawn with a legacy program: through the render API when the program can (the OpenGL device compiles the
	 * same text), through the facade otherwise (a program whose uniforms the game sends itself, dementia's lamps).
	 * @param vertexShader the vertex stage
	 * @param fragmentShader the fragment stage
	 */
	public ComponentRenderMeshPalette(final Uri vertexShader, final Uri fragmentShader) {
		this.renderTransform = new TransformRender();
		this.legacyVertex = vertexShader;
		this.legacyFragment = fragmentShader;
		setApiProgram(vertexShader, fragmentShader);
	}

	/**
	 * A palette mesh drawn with a native program through the render API; the legacy stages are the fallback when it cannot be drawn
	 * that way, made only then.
	 * @param legacyVertex the legacy vertex stage (null for none)
	 * @param legacyFragment the legacy fragment stage
	 * @param nativeVertex the native vertex stage
	 * @param nativeFragment the native fragment stage
	 */
	public ComponentRenderMeshPalette(final Uri legacyVertex, final Uri legacyFragment, final Uri nativeVertex, final Uri nativeFragment) {
		this.renderTransform = new TransformRender();
		this.legacyVertex = legacyVertex;
		this.legacyFragment = legacyFragment;
		setApiProgram(nativeVertex, nativeFragment);
	}

	private boolean ensureFacade() {
		if (this.program == null && this.legacyVertex != null) {
			this.program = ShaderAssembler.program(this.legacyVertex, this.legacyFragment);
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
		if (component instanceof ComponentTexturePalette refTyped) {
			this.texture = refTyped;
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
		if (!renderThroughApi(context) && facadeUsable("ComponentRenderMeshPalette")) {
			drawThroughFacade(() -> renderThroughFacade(context));
		}
	}

	/** The palette mesh through gale's render API; false when the facade has to draw it. */
	private boolean renderThroughApi(final RenderContext context) {
		final MeshDrawer drawer = apiDrawer(context);
		if (drawer == null || this.mesh == null || this.texture == null || this.renderTransform.getPositionning() == null) {
			return false;
		}
		final GpuTexture palette = this.texture.getGpuTexture();
		if (palette == null) {
			return false;
		}
		if (this.mesh.getMesh() == null) {
			return false;
		}
		final MeshDraw draw = this.mesh.getMesh().drawInfo();
		this.sets.texture("in_textureBase", palette, this.texture.getSamplerDesc());
		final SceneDraw scene = context.getScene();
		return drawer.draw(scene, new MeshDrawer.Request().extras(drawExtras()).mesh(draw, true)
				.transform(this.renderTransform.getPositionning().getTransform().getOpenGLMatrix())
				.lights(nearestLights(context, this.renderTransform.getPositionning())).material(this.sets));
	}

	/**
	 * The palette mesh through the facade (the legacy path, kept until the programs of the callers are on the render API: the
	 * facade goes with R4.6).
	 * @deprecated the facade goes with lot R4.6
	 */
	@Deprecated
	private void renderThroughFacade(final RenderContext context) {
		if (!ensureFacade()) {
			warnNoFallback("ComponentRenderMeshPalette");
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
		this.mesh.renderArrays();
		// remove all element to render:
		this.renderTransform.unBindForRendering();
		if (this.renderShadow != null) {
			this.renderShadow.unBindForRendering();
		}
		if (this.renderLight != null) {
			this.renderLight.unBindForRendering();
		}
		this.texture.unBindForRendering();
		this.mesh.unBindForRendering();
		// Disable program:
		this.program.unUse();
	}
}
