package org.atriasoft.ege.shadow;

import java.util.List;

import org.atriasoft.ege.engines.EngineShadow.MeshPositionPair;
import org.atriasoft.ege.engines.ShadowCaster;
import org.atriasoft.ege.render.SceneView;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.gale.backend3d.GlState;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.backend3d.OpenGL.Flag;
import org.atriasoft.gale.render.DepthAttachment;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.RenderTarget;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.gl.GlDevice;
import org.atriasoft.gale.render.gl.GlInterop;
import org.atriasoft.gale.resource.ResourceProgram;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * GPU resources for a single shadow map: the depth-only target of gale's render API it is drawn into (one DEPTH24
 * texture, sampled with comparison, made and resized by the target pool of the scene passes: {@link #attach}), the pass
 * that draws into it, and the depth program the casters of the facade draw with.
 * <p>
 * The pass is a pass of the render API (gale/doc/RENDER_API.md, pilot 1 of R4): depth only, cleared to 1, stored. What
 * casts draws in it, first through the render API ({@link ShadowDepthDraw}: the meshes of the entities, and the
 * {@link ShadowCaster}s that draw through it; a pipeline per vertex layout with a depth bias of 1 and 1, the light matrix
 * as it is, depth in [-1, 1], as push constants: the depth program converts the depth to [0, 1] after the product, the
 * way the facade's viewport transform does, so the maps are the facade's to the bit), then, when a caster still draws through the OpenGL facade (dementia,
 * eMapRender, the lab: they move in lots R4.4, R4.5 and R4.3g), through the facade with its depth test, its polygon offset
 * (1, 1: the same bias) and its program, set only when such a caster comes ({@link #beginFacadeDraws}). The receivers
 * sample the map through the facade too, by its OpenGL name ({@link #getDepthTextureId()}), which carries the parameters
 * of the {@link SamplerDesc#SHADOW} sampler (linear, white border, hardware comparison LEQUAL), or through the set 0 of
 * the view.
 * <p>
 * One instance is created per cascade of each shadow caster. The light matrix it keeps ({@link #getLightSpaceMatrix()})
 * is the one of the receivers, with a depth in [-1, 1]: only the draws of the render API get it converted.
 *
 * @see org.atriasoft.ege.engines.EngineShadow
 */
public class ShadowMapResources {
	private static final Logger LOGGER = LoggerFactory.getLogger(ShadowMapResources.class);
	/** Label of the passes, for the debug tools. */
	private static final String LABEL = "ege.shadowMap";
	/** Warned about a caster of the facade skipped where the facade cannot run (once per run). */
	private static volatile boolean warnedNoFacade;

	// Depth-pass shader of the casters of the facade
	private ResourceProgram depthProgram;
	private int depthMatTransform = -1;
	private int depthLightSpaceMatrix = -1;

	/** The depth target, made by the pool of the scene passes; null before the first pass and after {@link #destroy()}. */
	private RenderTarget target;
	/** The generation of the target whose OpenGL name is {@link #depthTextureId}, 0 for none. */
	private long namedGeneration = 0;
	/** OpenGL name of the depth texture, for the receivers of the facade; -1 when there is none (no target, or no OpenGL). */
	private int depthTextureId = -1;
	/** The pass begun by {@link #beginDepthPass} and not ended yet. */
	private RenderPassEncoder pass;
	/** What the casters of the render API draw with in the open pass, null when the program cannot be drawn on the device. */
	private ShadowDepthDraw draw;
	/** The drawer has no program here, on a device the facade draws on: the meshes of the entities go through the facade. */
	private boolean meshesThroughFacade;
	/** Whether the state of the facade is set for its casters in the open pass. */
	private boolean facadeBegun;

	// The light-space matrix computed for this shadow map
	private Matrix4f lightSpaceMatrix = Matrix4f.IDENTITY;

	public ShadowMapResources() {
	}

	/**
	 * Initialize the depth-pass shader program of the casters of the facade.
	 * Must be called once before rendering (requires OpenGL context). Nothing where the facade cannot run (Vulkan): no caster
	 * of the facade can draw there ({@link #beginFacadeDraws()} skips them).
	 */
	@SuppressWarnings("deprecation")
	public void init() {
		if (!SceneView.facadeUsable()) {
			return;
		}
		this.depthProgram = ResourceProgram.create(
				new Uri("DATA", "shadow/depthPass.vert", "ege"),
				new Uri("DATA", "shadow/depthPass.frag", "ege"));
		if (this.depthProgram != null) {
			this.depthMatTransform = this.depthProgram.getUniform("in_matrixTransformation");
			this.depthLightSpaceMatrix = this.depthProgram.getUniform("in_lightSpaceMatrix");
		} else {
			LOGGER.error("Failed to create depth-pass shader program");
		}
	}

	/**
	 * Take the depth target the pool of the scene passes made (or resized, or made again) for this frame. A target made
	 * again (another generation) gets the parameters of the {@link SamplerDesc#SHADOW} sampler for the receivers of the
	 * facade, which have no sampler: a texture the facade samples carries them.
	 *
	 * @param renderDevice the device of the frame
	 * @param depthTarget  the target of this map, null when the pool could not make it (the map is not drawn then)
	 * @param generation   its generation in the pool, it changes whenever its texture was made again
	 */
	public void attach(final RenderDevice renderDevice, final RenderTarget depthTarget, final long generation) {
		final RenderTarget before = this.target;
		this.target = depthTarget;
		if (depthTarget == null) {
			this.namedGeneration = 0;
			this.depthTextureId = -1;
			return;
		}
		// another target object is another texture, whatever its generation: pools count their own generations
		if (before != depthTarget || this.namedGeneration != generation) {
			this.namedGeneration = generation;
			// no OpenGL name, nothing to sample through the facade, under another device
			this.depthTextureId = renderDevice instanceof GlDevice
					? GlInterop.glName(depthTarget.depth(), SamplerDesc.SHADOW)
					: -1;
		}
	}

	/**
	 * Render a single mesh into the shadow map depth buffer through the render API.
	 *
	 * @param pair The mesh+position pair to render
	 */
	public void renderMeshDepth(final MeshPositionPair pair) {
		if (pair == null) {
			return;
		}
		if (this.draw == null) {
			if (this.meshesThroughFacade) {
				// no native depth program (a build without the shaders): the mesh draws as it did before R4.3b
				beginFacadeDraws();
				renderFacadeCasterDepth(new FacadeMesh(pair));
			}
			return;
		}
		this.draw.draw(pair.position.getTransform().getOpenGLMatrix(), pair.mesh.drawInfo());
	}

	/** A mesh of an entity drawn through the facade, when the depth program of the render API cannot be had. */
	private static final class FacadeMesh implements ShadowCaster {
		private final MeshPositionPair pair;

		FacadeMesh(final MeshPositionPair pair) {
			this.pair = pair;
		}

		@Override
		public Matrix4f getShadowTransform() {
			return this.pair.position.getTransform().getOpenGLMatrix();
		}

		@Override
		public void renderShadowDepth() {
			this.pair.mesh.bindForRendering();
			this.pair.mesh.render();
			this.pair.mesh.unBindForRendering();
		}
	}

	/**
	 * Draw the depth of a registered {@link ShadowCaster} that draws through the render API
	 * ({@link ShadowCaster#drawsThroughRenderApi()}) into the pass begun by a successful {@link #beginDepthPass}.
	 *
	 * @param caster the geometry to draw
	 */
	public void renderCasterDepth(final ShadowCaster caster) {
		if (this.draw == null || caster == null) {
			return;
		}
		caster.renderShadowDepth(this.draw);
	}

	/**
	 * Set the state of the facade for the casters that still draw through it: the depth test, the polygon offset (factor
	 * 1, units 1: the bias of the pipelines of the render API) and the depth program with the light matrix of the
	 * receivers (a depth in [-1, 1]: the facade draws in it). Called once per pass, after the draws of the render API and
	 * only when a caster of the facade comes: a pass the facade alone draws costs no hand-back, and the facade is not
	 * touched by a pass that has no caster of its own. The state is given back by {@link #endDepthPass()} and, for the
	 * caller, by {@link CallerState#restore()}.
	 */
	@SuppressWarnings("deprecation")
	public void beginFacadeDraws() {
		if (this.pass == null || this.facadeBegun) {
			return;
		}
		if (this.depthProgram == null) {
			if (!SceneView.facadeUsable() && !ShadowMapResources.warnedNoFacade) {
				ShadowMapResources.warnedNoFacade = true;
				LOGGER.warn("The casters that draw through the facade cast no shadow where the facade cannot run: draw them through the render API (ShadowCaster.drawsThroughRenderApi)");
			}
			return;
		}
		this.facadeBegun = true;
		// Small polygon offset to prevent shadow acne on angled surfaces; keep values low to avoid a visible gap between
		// objects and their shadows.
		OpenGL.enable(Flag.flag_depthTest);
		OpenGL.enable(Flag.flag_polygonOffsetFill);
		OpenGL.polygonOffset(1.0f, 1.0f);
		OpenGL.updateAllFlags();
		this.depthProgram.use();
		this.depthProgram.uniformMatrix(this.depthLightSpaceMatrix, this.lightSpaceMatrix);
	}

	/**
	 * Draw the depth of a registered {@link ShadowCaster} that still draws through the facade into the pass begun by a
	 * successful {@link #beginDepthPass}, after {@link #beginFacadeDraws()}.
	 *
	 * @param caster the geometry to draw
	 */
	public void renderFacadeCasterDepth(final ShadowCaster caster) {
		if (!this.facadeBegun || caster == null) {
			return;
		}
		this.depthProgram.uniformMatrix(this.depthMatTransform, caster.getShadowTransform());
		OpenGL.updateAllFlags();
		caster.renderShadowDepth();
	}

	/**
	 * Begin a shadow depth pass: open a depth-only pass of the render API on the target (the viewport is the whole map,
	 * the depth is cleared to 1), ready for the draws of the render API ({@link #renderMeshDepth},
	 * {@link #renderCasterDepth}); the casters of the facade follow with {@link #beginFacadeDraws()}.
	 * <p>
	 * The state of the facade is NOT saved here: capture it once with {@link CallerState#capture()} before the depth
	 * passes of a frame and restore it once after the last {@link #endDepthPass()} (in a {@code finally}, after ending a
	 * pass left open by an exception). The framebuffers, the viewport, the scissor box and the program are given back by
	 * the pass itself when it closes.
	 *
	 * @param frame            the frame of the device being drawn
	 * @param renderDevice     the device of the frame
	 * @param depthTarget      the target of the map from the pool of the scene passes, null when it could not be made
	 * @param generation       its generation in the pool
	 * @param lightSpaceMatrix The light's view-projection matrix, with a depth in [-1, 1]: converted for the draws of the
	 *                         render API, given as it is to the casters of the facade and kept for the receivers
	 * @param drawer           the depth program and the pipelines of the casters of the render API
	 * @return whether the pass is open: only then draw the meshes and call {@link #endDepthPass()}; false without a target
	 *         (logged by the pool)
	 */
	public boolean beginDepthPass(final Frame frame, final RenderDevice renderDevice, final RenderTarget depthTarget, final long generation,
			final Matrix4f lightSpaceMatrix, final ShadowDepthDrawer drawer) {
		this.lightSpaceMatrix = lightSpaceMatrix;
		attach(renderDevice, depthTarget, generation);
		if (depthTarget == null) {
			return false;
		}
		this.pass = frame.encoder().beginPass(new RenderPassDesc(LABEL, List.of(),
				new DepthAttachment(TextureView.of(depthTarget.depth()), LoadOp.CLEAR, StoreOp.STORE, 1.0f, null, null), null));
		this.draw = drawer.ready(renderDevice) ? new ShadowDepthDraw(drawer, this.pass, lightSpaceMatrix) : null;
		this.meshesThroughFacade = this.draw == null && renderDevice instanceof GlDevice;
		this.facadeBegun = false;
		return true;
	}

	/**
	 * End a depth pass begun by a successful {@link #beginDepthPass}: unbind the depth program and turn the polygon offset
	 * off if the facade drew, then close the pass of the render API (which binds again the framebuffers, the viewport, the
	 * scissor box and the program the facade had). Calling it again changes nothing more.
	 */
	public void endDepthPass() {
		if (this.pass == null) {
			return;
		}
		final RenderPassEncoder open = this.pass;
		this.pass = null;
		this.draw = null;
		try {
			if (this.facadeBegun) {
				this.facadeBegun = false;
				this.depthProgram.unUse();
				// Restore polygon offset state
				OpenGL.disable(Flag.flag_polygonOffsetFill);
				OpenGL.polygonOffset(0.0f, 0.0f);
				OpenGL.updateAllFlags();
			}
		} finally {
			open.close();
		}
	}

	/**
	 * Forget the depth target (the pool of the scene passes gives it back, {@code EngineShadow.release()} drops it there)
	 * and give back the reference to the depth program. Nothing is drawn afterwards ({@link #isReady()} is false).
	 */
	public void destroy() {
		this.target = null;
		this.namedGeneration = 0;
		this.depthTextureId = -1;
		this.draw = null;
		if (this.depthProgram != null) {
			this.depthProgram.release();
			this.depthProgram = null;
		}
	}

	/**
	 * @return The OpenGL texture name of the depth texture (for sampling in the
	 *         shaders of the facade, with the parameters of the
	 *         {@link SamplerDesc#SHADOW} sampler), -1 when there is none (no
	 *         pass yet, or a device that is not OpenGL)
	 */
	public int getDepthTextureId() {
		return this.depthTextureId;
	}

	/** @return The depth texture of the render API, null before the first pass */
	public GpuTexture getDepthTexture() {
		return this.target == null ? null : this.target.depth();
	}

	/** @return The light-space matrix used for the last depth pass */
	public Matrix4f getLightSpaceMatrix() {
		return this.lightSpaceMatrix;
	}

	/** @return true if the target is made */
	public boolean isReady() {
		return this.target != null;
	}

	/**
	 * The state of the facade the depth passes change: depth test and polygon
	 * offset (fill flag, factor, units) asked for, and the program in use
	 * (with the framebuffers and the viewport, which the passes of the render
	 * API give back themselves). Captured once before the passes of a frame
	 * and given back once after, so that the shadow maps never leave the
	 * caller drawing with the state of a depth pass. It is the state gale
	 * tracks ({@link OpenGL#captureState()}), nothing is read back from
	 * OpenGL. Nothing where the facade cannot run (Vulkan): no caster of the
	 * facade draws there, the passes of the render API carry their state.
	 */
	public static final class CallerState {
		/** The state of the facade, null where it cannot run. */
		private final GlState state;

		private CallerState(final GlState state) {
			this.state = state;
		}

		/** The state of the facade now (nothing where it cannot run). */
		@SuppressWarnings("deprecation")
		public static CallerState capture() {
			return new CallerState(SceneView.facadeUsable() ? OpenGL.captureState() : null);
		}

		/** Set the captured depth test, polygon offset, program, framebuffers and viewport again. */
		public void restore() {
			if (this.state != null) {
				OpenGL.restoreState(this.state);
			}
		}
	}
}
