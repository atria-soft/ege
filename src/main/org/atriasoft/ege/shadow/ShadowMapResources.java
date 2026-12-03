package org.atriasoft.ege.shadow;

import java.util.List;

import org.atriasoft.ege.engines.EngineShadow.MeshPositionPair;
import org.atriasoft.ege.engines.ShadowCaster;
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
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.RenderTarget;
import org.atriasoft.gale.render.RenderTargetDesc;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.gl.GlDevice;
import org.atriasoft.gale.render.gl.GlInterop;
import org.atriasoft.gale.resource.ResourceProgram;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * GPU resources for a single shadow map: a depth-only target of gale's render
 * API (one DEPTH24 texture, sampled with comparison), the pass that draws
 * into it, and the depth-pass shader program.
 * <p>
 * The pass is a pass of the render API (gale/doc/RENDER_API.md, pilot 1 of
 * R4): depth only, cleared to 1, stored. What casts still draws through the
 * OpenGL facade inside it (the casters are not migrated yet, section 4 of the
 * document): the depth test, the polygon offset and the depth program are
 * those of the facade, set when the pass opens. The receivers sample the map
 * through the facade too, by its OpenGL name ({@link #getDepthTextureId()}),
 * which carries the parameters of the {@link SamplerDesc#SHADOW} sampler
 * (linear, white border, hardware comparison LEQUAL).
 * <p>
 * One instance is created per cascade of each shadow caster.
 *
 * @see org.atriasoft.ege.engines.EngineShadow
 */
public class ShadowMapResources {
	private static final Logger LOGGER = LoggerFactory.getLogger(ShadowMapResources.class);
	/** Label of the targets and of the passes, for the debug tools. */
	private static final String LABEL = "ege.shadowMap";

	// Depth-pass shader
	private ResourceProgram depthProgram;
	private int depthMatTransform = -1;
	private int depthLightSpaceMatrix = -1;

	/** The depth target, on {@link #device}; null before the first pass and after {@link #destroy()}. */
	private RenderTarget target;
	/** The device the target was made on. */
	private RenderDevice device;
	/** The generation of the target whose OpenGL name is {@link #depthTextureId}, 0 for none. */
	private int namedGeneration = 0;
	/** OpenGL name of the depth texture, for the receivers of the facade; -1 when there is none (no target, or no OpenGL). */
	private int depthTextureId = -1;
	/** The size whose failure was logged, 0 when the last attempt worked: a size the device refuses is logged once. */
	private int loggedFailureSize = 0;
	/** The pass begun by {@link #beginDepthPass} and not ended yet. */
	private RenderPassEncoder pass;

	// The light-space matrix computed for this shadow map
	private Matrix4f lightSpaceMatrix = Matrix4f.IDENTITY;

	public ShadowMapResources() {
	}

	/**
	 * Initialize the depth-pass shader program.
	 * Must be called once before rendering (requires OpenGL context).
	 */
	public void init() {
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
	 * Ensure the depth target exists on {@code renderDevice} and has the requested size: made at the first call, made
	 * again on another device (a context made again) or at another size (the old texture goes through
	 * {@code destroyLater}: a frame in flight may still sample it). Each new texture gets the parameters of the
	 * {@link SamplerDesc#SHADOW} sampler for the receivers of the facade.
	 *
	 * @param renderDevice the device of the frame
	 * @param width        Shadow map width in pixels
	 * @param height       Shadow map height in pixels
	 * @throws RenderException when the device cannot make the texture
	 */
	public void ensureTarget(final RenderDevice renderDevice, final int width, final int height) {
		if (this.target != null && this.device != renderDevice) {
			dropTarget();
		}
		if (this.target == null) {
			this.target = RenderTarget.create(renderDevice,
					new RenderTargetDesc(LABEL, width, height, List.of(), TextureFormat.DEPTH24, 1));
			this.device = renderDevice;
			LOGGER.debug("Created shadow map target: {}x{}", width, height);
		} else if (this.target.ensureSize(width, height)) {
			LOGGER.debug("Resized shadow map target: {}x{}", width, height);
		}
		if (this.namedGeneration != this.target.generation()) {
			this.namedGeneration = this.target.generation();
			// The receivers bind the texture through the facade, which has no sampler: the texture carries the parameters
			// of the comparison sampler (no OpenGL name, nothing to sample through the facade, under another device).
			this.depthTextureId = renderDevice instanceof GlDevice
					? GlInterop.glName(this.target.depth(), SamplerDesc.SHADOW)
					: -1;
		}
	}

	private void dropTarget() {
		if (this.target != null) {
			this.target.destroy();
			this.target = null;
		}
		this.device = null;
		this.namedGeneration = 0;
		this.depthTextureId = -1;
	}

	/**
	 * Render a single mesh into the shadow map depth buffer.
	 *
	 * @param pair The mesh+position pair to render
	 */
	public void renderMeshDepth(final MeshPositionPair pair) {
		if (this.depthProgram == null || pair == null) {
			return;
		}
		final Matrix4f transformMatrix = pair.position.getTransform().getOpenGLMatrix();
		this.depthProgram.uniformMatrix(this.depthMatTransform, transformMatrix);

		pair.bind.run();
		OpenGL.updateAllFlags();
		pair.render.run();
		pair.unbind.run();
	}

	/**
	 * Draw the depth of a registered {@link ShadowCaster} into the pass begun
	 * by a successful {@link #beginDepthPass}.
	 *
	 * @param caster the geometry to draw
	 */
	public void renderCasterDepth(final ShadowCaster caster) {
		if (this.depthProgram == null || caster == null) {
			return;
		}
		this.depthProgram.uniformMatrix(this.depthMatTransform, caster.getShadowTransform());
		OpenGL.updateAllFlags();
		caster.renderShadowDepth();
	}

	/**
	 * Begin a shadow depth pass: open a depth-only pass of the render API on the
	 * target (made or resized first; the pass binds it, sets the viewport to
	 * the whole map and clears the depth to 1), then set what the casters of
	 * the facade draw with: the depth test, the polygon offset (factor 1, units
	 * 1) and the depth program.
	 * <p>
	 * The state of the facade is NOT saved here: capture it once with
	 * {@link CallerState#capture()} before the depth passes of a frame and
	 * restore it once after the last {@link #endDepthPass()} (in a
	 * {@code finally}, after ending a pass left open by an exception). The
	 * framebuffers, the viewport, the scissor box and the program are given
	 * back by the pass itself when it closes.
	 *
	 * @param frame            the frame of the device being drawn
	 * @param renderDevice     the device of the frame
	 * @param resolution       Shadow map resolution (width = height)
	 * @param lightSpaceMatrix The light's view-projection matrix
	 * @return whether the pass is open: only then draw the meshes and call {@link #endDepthPass()}; false without
	 *         program, for a resolution of 0 or less, or for a map the device cannot make (logged)
	 */
	public boolean beginDepthPass(final Frame frame, final RenderDevice renderDevice, final int resolution,
			final Matrix4f lightSpaceMatrix) {
		this.lightSpaceMatrix = lightSpaceMatrix;
		if (this.depthProgram == null || resolution <= 0) {
			return false;
		}
		try {
			ensureTarget(renderDevice, resolution, resolution);
			this.pass = frame.encoder().beginPass(new RenderPassDesc(LABEL, List.of(),
					new DepthAttachment(TextureView.of(this.target.depth()), LoadOp.CLEAR, StoreOp.STORE, 1.0f, null, null),
					null));
			this.loggedFailureSize = 0;
		} catch (final RenderException ex) {
			// a size above the limit of the device fails again each cascade of each frame: say it once per size
			if (this.loggedFailureSize != resolution) {
				this.loggedFailureSize = resolution;
				LOGGER.error("Failed to make the shadow map target ({}x{})", resolution, resolution, ex);
			}
			dropTarget();
			return false;
		}
		// The casters draw through the facade inside the pass (gale/doc/RENDER_API.md section 4): their depth test, their
		// polygon offset and their program are the facade's. Small polygon offset to prevent shadow acne on angled
		// surfaces; keep values low to avoid a visible gap between objects and their shadows.
		OpenGL.enable(Flag.flag_depthTest);
		OpenGL.enable(Flag.flag_polygonOffsetFill);
		OpenGL.polygonOffset(1.0f, 1.0f);
		OpenGL.updateAllFlags();
		this.depthProgram.use();
		this.depthProgram.uniformMatrix(this.depthLightSpaceMatrix, lightSpaceMatrix);
		return true;
	}

	/**
	 * End a depth pass begun by a successful {@link #beginDepthPass}: unbind
	 * the depth program, turn the polygon offset off, then close the pass of
	 * the render API (which binds again the framebuffers, the viewport, the
	 * scissor box and the program the facade had). Calling it again changes
	 * nothing more.
	 */
	public void endDepthPass() {
		if (this.pass == null) {
			return;
		}
		final RenderPassEncoder open = this.pass;
		this.pass = null;
		try {
			if (this.depthProgram != null) {
				this.depthProgram.unUse();
			}
			// Restore polygon offset state
			OpenGL.disable(Flag.flag_polygonOffsetFill);
			OpenGL.polygonOffset(0.0f, 0.0f);
			OpenGL.updateAllFlags();
		} finally {
			open.close();
		}
	}

	/**
	 * Release all GPU resources: the depth texture (through
	 * {@code destroyLater}, once the frames in flight are over) and the
	 * reference to the depth program. Nothing is drawn afterwards
	 * ({@link #isReady()} is false).
	 */
	public void destroy() {
		dropTarget();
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

	/** @return true if the target is made and the depth program ready */
	public boolean isReady() {
		return this.target != null && this.depthProgram != null;
	}

	/**
	 * The state of the facade the depth passes change: depth test and polygon
	 * offset (fill flag, factor, units) asked for, and the program in use
	 * (with the framebuffers and the viewport, which the passes of the render
	 * API give back themselves). Captured once before the passes of a frame
	 * and given back once after, so that the shadow maps never leave the
	 * caller drawing with the state of a depth pass. It is the state gale
	 * tracks ({@link OpenGL#captureState()}), nothing is read back from
	 * OpenGL.
	 */
	public static final class CallerState {
		private final GlState state;

		private CallerState(final GlState state) {
			this.state = state;
		}

		/** The state of the facade now. */
		public static CallerState capture() {
			return new CallerState(OpenGL.captureState());
		}

		/** Set the captured depth test, polygon offset, program, framebuffers and viewport again. */
		public void restore() {
			OpenGL.restoreState(this.state);
		}
	}
}
