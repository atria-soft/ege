package org.atriasoft.ege.shadow;

import java.util.List;

import org.atriasoft.ege.engines.EngineShadow.MeshPositionPair;
import org.atriasoft.ege.engines.ShadowCaster;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.gale.render.DepthAttachment;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.RenderTarget;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureView;

/**
 * GPU resources for a single shadow map: the depth-only target of gale's render API it is drawn into (one DEPTH24
 * texture, sampled with comparison, made and resized by the target pool of the scene passes) and the pass
 * that draws into it.
 * <p>
 * The pass is a pass of the render API (gale/doc/RENDER_API.md, pilot 1 of R4): depth only, cleared to 1, stored. What
 * casts draws in it through the render API ({@link ShadowDepthDraw}: the meshes of the entities, and the
 * {@link ShadowCaster}s; a pipeline per vertex layout with a depth bias of 1 and 1, the light matrix as it is, depth in
 * [-1, 1], as push constants: the depth program converts the depth to [0, 1] after the product). The receivers sample the map
 * through the set 0 of the view.
 * <p>
 * One instance is created per cascade of each shadow caster. The light matrix it keeps ({@link #getLightSpaceMatrix()})
 * is the one of the receivers, with a depth in [-1, 1]: only the draws of the render API get it converted.
 *
 * @see org.atriasoft.ege.engines.EngineShadow
 */
public class ShadowMapResources {
	/** Label of the passes, for the debug tools. */
	private static final String LABEL = "ege.shadowMap";
	/** The depth target, made by the pool of the scene passes; null before the first pass and after {@link #destroy()}. */
	private RenderTarget target;
	/** The pass begun by {@link #beginDepthPass} and not ended yet. */
	private RenderPassEncoder pass;
	/** What the casters of the render API draw with in the open pass, null when the program cannot be drawn on the device. */
	private ShadowDepthDraw draw;

	// The light-space matrix computed for this shadow map
	private Matrix4f lightSpaceMatrix = Matrix4f.IDENTITY;

	public ShadowMapResources() {
	}

	/**
	 * Take the depth target the pool of the scene passes made (or resized, or made again) for this frame.
	 *
	 * @param depthTarget the target of this map, null when the pool could not make it (the map is not drawn then)
	 */
	private void attach(final RenderTarget depthTarget) {
		this.target = depthTarget;
	}

	/**
	 * Render a single mesh into the shadow map depth buffer through the render API.
	 *
	 * @param pair The mesh+position pair to render
	 */
	public void renderMeshDepth(final MeshPositionPair pair) {
		if (pair == null || this.draw == null) {
			return;
		}
		this.draw.draw(pair.position.getTransform().getOpenGLMatrix(), pair.mesh.drawInfo());
	}

	/**
	 * Draw the depth of a registered {@link ShadowCaster} into the pass begun by a successful {@link #beginDepthPass}.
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
	 * Begin a shadow depth pass: open a depth-only pass of the render API on the target (the viewport is the whole map,
	 * the depth is cleared to 1), ready for the draws of the render API ({@link #renderMeshDepth}, {@link #renderCasterDepth}).
	 * The framebuffers, the viewport, the scissor box and the program are given back by the pass itself when it closes.
	 *
	 * @param frame            the frame of the device being drawn
	 * @param renderDevice     the device of the frame
	 * @param depthTarget      the target of the map from the pool of the scene passes, null when it could not be made
	 * @param lightSpaceMatrix The light's view-projection matrix, with a depth in [-1, 1]: converted for the draws of the
	 *                         render API and kept for the receivers
	 * @param drawer           the depth program and the pipelines of the casters
	 * @return whether the pass is open: only then draw the meshes and call {@link #endDepthPass()}; false without a target
	 *         (logged by the pool)
	 */
	public boolean beginDepthPass(final Frame frame, final RenderDevice renderDevice, final RenderTarget depthTarget,
			final Matrix4f lightSpaceMatrix, final ShadowDepthDrawer drawer) {
		this.lightSpaceMatrix = lightSpaceMatrix;
		attach(depthTarget);
		if (depthTarget == null) {
			return false;
		}
		this.pass = frame.encoder().beginPass(new RenderPassDesc(LABEL, List.of(),
				new DepthAttachment(TextureView.of(depthTarget.depth()), LoadOp.CLEAR, StoreOp.STORE, 1.0f, null, null), null));
		this.draw = drawer.ready(renderDevice) ? new ShadowDepthDraw(drawer, this.pass, lightSpaceMatrix) : null;
		return true;
	}

	/**
	 * End a depth pass begun by a successful {@link #beginDepthPass}: close the pass of the render API. Calling it again
	 * changes nothing more.
	 */
	public void endDepthPass() {
		if (this.pass == null) {
			return;
		}
		final RenderPassEncoder open = this.pass;
		this.pass = null;
		this.draw = null;
		open.close();
	}

	/**
	 * Forget the depth target (the pool of the scene passes gives it back, {@code EngineShadow.release()} drops it there).
	 * Nothing is drawn afterwards ({@link #isReady()} is false).
	 */
	public void destroy() {
		this.target = null;
		this.draw = null;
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
}
