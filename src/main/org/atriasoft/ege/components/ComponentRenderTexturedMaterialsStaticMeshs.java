package org.atriasoft.ege.components;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.atriasoft.ege.Component;
import org.atriasoft.ege.components.part.LightRender;
import org.atriasoft.ege.components.part.MaterialsRender;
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
import org.atriasoft.loader3d.resources.ResourceStaticMesh;

public class ComponentRenderTexturedMaterialsStaticMeshs extends ComponentRender {
	ComponentStaticMeshs meshs = null;
	ComponentTextures textures = null;
	ComponentMaterials materials = null;
	ResourceProgram program = null;
	LightRender renderLight = null;
	MaterialsRender renderMaterials = null;
	TransformRender renderTransform = null;
	private boolean lightInitialized = false;

	private Uri legacyVertex;
	private Uri legacyFragment;
	private ComponentMaterials materialsComponent = null;
	/** The set 1 of each key (its texture and its material). */
	private final Map<String, MaterialSets> sets = new HashMap<>();

	/**
	 * Meshes drawn with a legacy program: through the render API when the program can, through the facade otherwise.
	 * @param vertexShader the vertex stage
	 * @param fragmentShader the fragment stage
	 */
	public ComponentRenderTexturedMaterialsStaticMeshs(final Uri vertexShader, final Uri fragmentShader) {
		this.renderTransform = new TransformRender();
		this.renderMaterials = new MaterialsRender();
		this.legacyVertex = vertexShader;
		this.legacyFragment = fragmentShader;
		setApiProgram(vertexShader, fragmentShader);
		ensureFacade();
	}

	/**
	 * Meshes drawn with a native program through the render API; the legacy stages are the fallback.
	 * @param legacyVertex the legacy vertex stage (null for none)
	 * @param legacyFragment the legacy fragment stage
	 * @param nativeVertex the native vertex stage
	 * @param nativeFragment the native fragment stage
	 */
	public ComponentRenderTexturedMaterialsStaticMeshs(final Uri legacyVertex, final Uri legacyFragment, final Uri nativeVertex, final Uri nativeFragment) {
		this.renderTransform = new TransformRender();
		this.renderMaterials = new MaterialsRender();
		this.legacyVertex = legacyVertex;
		this.legacyFragment = legacyFragment;
		setApiProgram(nativeVertex, nativeFragment);
	}

	private boolean ensureFacade() {
		if (this.program == null && this.legacyVertex != null) {
			this.program = ResourceProgram.create(this.legacyVertex, this.legacyFragment);
			if (this.program != null) {
				this.renderTransform.init(this.program);
				this.renderMaterials.init(this.program);
			}
		}
		return this.program != null;
	}

	@Override
	public void addFriendComponent(final Component component) {
		if (component instanceof ComponentStaticMeshs refTyped) {
			this.meshs = refTyped;
		}
		if (component instanceof ComponentTextures refTyped) {
			this.textures = refTyped;
			askTextures();
		}
		if (component instanceof ComponentMaterials refTyped) {
			this.renderMaterials.setMaterial(refTyped);
			this.materialsComponent = refTyped;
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
		if (!renderThroughApi(context) && facadeUsable("ComponentRenderTexturedMaterialsStaticMeshs")) {
			renderThroughFacade(context);
		}
	}

	/**
	 * Every mesh through gale's render API; false (nothing drawn) when the facade has to draw them all: a frame never mixes the two
	 * for one component, so the meshes of a key that cannot be drawn leave the others to the facade as well.
	 */
	private boolean renderThroughApi(final RenderContext context) {
		final MeshDrawer drawer = apiDrawer(context);
		if (drawer == null || this.meshs == null || this.textures == null || this.materialsComponent == null
				|| this.renderTransform.getPositionning() == null) {
			return false;
		}
		final SceneDraw scene = context.getScene();
		final Set<String> keys = this.meshs.getKeys();
		final List<MeshDrawer.Request> requests = new ArrayList<>();
		// every texture is asked for before one is found missing: they are made together by the next renderAhead
		boolean ready = true;
		for (final String key : keys) {
			final Uri file = this.textures.getUri(key);
			if (file == null || this.meshs.getMesh(key) == null) {
				return false;
			}
			ready &= scene.mipTexture(file).texture() != null;
		}
		if (!ready) {
			return false;
		}
		for (final String key : keys) {
			final ResourceStaticMesh mesh = this.meshs.getMesh(key);
			final MipTexture image = scene.mipTexture(this.textures.getUri(key));
			final MeshDraw draw = mesh.drawInfo();
			if (draw == null) {
				return false;
			}
			final MaterialSets set = this.sets.computeIfAbsent(key, name -> new MaterialSets());
			set.texture("in_textureBase", image.texture(), MipTexture.SAMPLER);
			set.material(this.materialsComponent.getMaterial(key));
			requests.add(new MeshDrawer.Request().mesh(draw, false)
					.transform(this.renderTransform.getPositionning().getTransform().getOpenGLMatrix())
					.lights(nearestLights(context, this.renderTransform.getPositionning())).material(set)
					.cull(image.hasAlpha() ? CullMode.NONE : CullMode.BACK));
		}
		if (!drawer.canDrawAll(scene, requests)) {
			return false;
		}
		for (final MeshDrawer.Request request : requests) {
			drawer.draw(scene, request);
		}
		return true;
	}

	/** The meshes through the facade (the legacy path, kept until R4.6). */
	@Deprecated
	private void renderThroughFacade(final RenderContext context) {
		if (!ensureFacade()) {
			warnNoFallback("ComponentRenderTexturedMaterialsStaticMeshs");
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
		// Select the program:
		this.program.use();
		// Bind all the element for the rendering:
		if (this.renderLight != null) {
			this.renderLight.bindForRendering(this.program, context.getEngineLight());
		}
		this.renderTransform.bindForRendering(this.program);
		final Set<String> keys = this.meshs.getKeys();

		for (final String key : keys) {
			this.meshs.bindForRendering(key);
			this.textures.bindForRendering(key);
			this.renderMaterials.bindForRendering(this.program, key);
			// update of flags is done asynchronously ==> need update before drawing...
			flushFacadeFlags();
			// Request the draw all the elements:
			this.meshs.render(key);
			// remove all element to render:
			this.renderMaterials.unBindForRendering();
			this.textures.unBindForRendering(key);
			this.meshs.unBindForRendering(key);
		}
		// remove all element to render:
		this.renderTransform.unBindForRendering();
		if (this.renderLight != null) {
			this.renderLight.unBindForRendering();
		}
		this.program.unUse();
	}
}
