package org.atriasoft.ege.render;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.atriasoft.ege.engines.EngineShadow;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.UniformData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What the render components of a scene share to draw through gale's render API (lot R4.3c of gale/doc/RENDER_R4.md):
 * the drawers (one per program, shared by every component that draws with it), the set 0 of the view ({@link ViewSet0}: camera,
 * projection in [0, 1], shadows), the shadow data of the view and the textures of the render API of the facade's textures
 * ({@link MipTexture}). One per environment, owned by {@link org.atriasoft.ege.engines.EngineRender}.
 * <p>
 * Life of a frame: {@link #prepare} before the view opens (the dummy shadow map, the levels of the textures: both need the
 * encoder outside any pass; called by the {@code render.prepare} pass of {@link ScenePasses.Phase#AHEAD}), then {@link #begin} when
 * the components of a view draw, {@link #end} after. A view drawn without a {@code renderAhead} has no dummy map: nothing draws
 * through the API for it (the facade does, as before) until a frame prepared it. Rendering thread only.
 */
public final class SceneDraw {
	private static final Logger LOGGER = LoggerFactory.getLogger(SceneDraw.class);

	private final ViewSet0 set0 = new ViewSet0();
	private final Map<String, MeshDrawer> drawers = new HashMap<>();
	private final Map<String, MipTexture> textures = new HashMap<>();
	private final Set<MipTexture> pending = new LinkedHashSet<>();
	private ViewPass view;
	private SceneView sceneView;
	private ViewSet0.Shadows shadows = ViewSet0.Shadows.none();
	private boolean set0Written;
	private Matrix4f projectionZeroToOne;
	private RenderDevice device;
	private int drawn;

	/**
	 * Make what needs the encoder outside a pass: the dummy shadow map of the set 0 and the levels of the textures asked for.
	 * @param current the device of the frame, null outside a frame (nothing is made)
	 * @param frame the frame being drawn, null outside one
	 */
	public void prepare(final RenderDevice current, final Frame frame) {
		if (current == null || frame == null) {
			return;
		}
		try {
			this.set0.prepare(current, frame);
		} catch (final RuntimeException e) {
			LOGGER.warn("The dummy shadow map cannot be made: the components do not draw through the render API ({})", e.getMessage());
		}
		for (final MipTexture texture : List.copyOf(this.pending)) {
			texture.prepare(current, frame);
		}
		this.pending.clear();
	}

	/**
	 * Start the draws of a view.
	 * @param pass the pass of the view, null when the view has none
	 * @param scene the view: its projection is the facade's, in [-1, 1]
	 * @param shadowEngine the shadow engine, null for no shadow
	 */
	public void begin(final ViewPass pass, final SceneView scene, final EngineShadow shadowEngine) {
		beginWith(pass, scene, ViewSet0.Shadows.of(shadowEngine));
	}

	/**
	 * Start the draws of a view with the shadow data it is given.
	 * @param pass the pass of the view, null when the view has none
	 * @param scene the view
	 * @param shadowData the shadows of the view ({@link ViewSet0.Shadows#none()} for none)
	 */
	void beginWith(final ViewPass pass, final SceneView scene, final ViewSet0.Shadows shadowData) {
		this.view = pass;
		this.sceneView = scene;
		this.set0Written = false;
		this.device = pass == null ? null : pass.device();
		this.shadows = shadowData;
		this.projectionZeroToOne = scene == null ? null : scene.projectionZeroToOne();
	}

	/** The draws of the view are done. */
	public void end() {
		this.view = null;
		this.sceneView = null;
		this.device = null;
		this.shadows = ViewSet0.Shadows.none();
	}

	/**
	 * Whether a drawer may draw into the view now: it has a pass with pixels on a device, a projection, and the set 0 is ready.
	 * @return false when the components draw through the facade this frame
	 */
	public boolean canDraw() {
		return this.view != null && this.device != null && this.sceneView != null && this.sceneView.projection() != null
				&& this.set0.dummyMap() != null && !this.view.isEmpty();
	}

	/**
	 * The pass of the view being drawn.
	 * @return the pass, null outside {@link #begin}
	 */
	public ViewPass view() {
		return this.view;
	}

	/**
	 * The device of the view.
	 * @return the device, null outside {@link #begin}
	 */
	public RenderDevice device() {
		return this.device;
	}

	/**
	 * The view being drawn.
	 * @return the view
	 */
	public SceneView sceneView() {
		return this.sceneView;
	}

	/**
	 * The projection of the view for a draw of the render API: depth in [0, 1] ({@link ClipSpace#zeroToOne}), made once per view.
	 * @return the matrix, null without a projection
	 */
	public Matrix4f projectionZeroToOne() {
		return this.projectionZeroToOne;
	}

	/**
	 * The shadow data of the view being drawn.
	 * @return the data, {@link ViewSet0.Shadows#none()} without shadow
	 */
	public ViewSet0.Shadows shadows() {
		return this.shadows;
	}

	/**
	 * The 12 shadow maps of the view, the dummy for those it does not have.
	 * @return 12 textures
	 */
	public List<GpuTexture> shadowMaps() {
		return this.set0.maps(this.shadows);
	}

	/**
	 * The set 0 of the programs of the view.
	 * @return the set
	 */
	public ViewSet0 set0() {
		return this.set0;
	}

	/**
	 * Write the View block once per view, bind the set 0 into the pass.
	 * @param encoder the encoder of the pass of the view
	 */
	void bindSet0(final RenderPassEncoder encoder) {
		if (!this.set0Written) {
			this.set0.write(this.sceneView, this.shadows);
			this.set0Written = true;
		}
		this.set0.bind(encoder, this.device, this.shadows);
	}

	/**
	 * The View block of the view being drawn (for the legacy programs that have no set 0: nothing reads it).
	 * @return the block
	 */
	UniformData viewBlock() {
		return this.set0.block();
	}

	/**
	 * The drawer of a program, made at the first call and shared.
	 * @param vertex the vertex stage
	 * @param fragment the fragment stage
	 * @return the drawer
	 */
	public MeshDrawer drawer(final Uri vertex, final Uri fragment) {
		return this.drawers.computeIfAbsent(vertex + "|" + fragment, key -> new MeshDrawer(vertex, fragment));
	}

	/**
	 * The texture of the render API of a PNG the facade textures with, shared; asked for now, made by the next {@link #prepare}.
	 * It is asked again every time this is called while it has no texture (a failed try of a past frame, a destroyed texture) or
	 * has one of another device than the view being drawn: only a file that cannot be decoded is left alone.
	 * @param uri the file
	 * @return the texture (its {@link MipTexture#texture()} is null until it is made)
	 */
	public MipTexture mipTexture(final Uri uri) {
		final MipTexture found = this.textures.computeIfAbsent(uri.toString(), key -> new MipTexture(uri));
		if (found.needsPrepare(this.device)) {
			this.pending.add(found);
		}
		return found;
	}

	/** Count a draw of a drawer (for the tests and the probes). */
	void drew() {
		this.drawn++;
	}

	/**
	 * How many draws of the render API the drawers made.
	 * @return the count
	 */
	public int drawCount() {
		return this.drawn;
	}

	/** Give every object back to its device ({@code destroyLater}); the next frame makes them again. */
	public void release() {
		for (final MeshDrawer drawer : this.drawers.values()) {
			drawer.release();
		}
		this.drawers.clear();
		for (final MipTexture texture : this.textures.values()) {
			texture.release();
		}
		this.textures.clear();
		this.pending.clear();
		this.set0.release();
	}
}
