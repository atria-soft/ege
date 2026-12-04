package org.atriasoft.ege.engines;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Vector;

import org.atriasoft.ege.Component;
import org.atriasoft.ege.Engine;
import org.atriasoft.ege.Environement;
import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.components.ComponentMesh;
import org.atriasoft.ege.components.ComponentPosition;
import org.atriasoft.ege.components.ComponentPostProcess;
import org.atriasoft.ege.postprocess.PostProcessEffect;
import org.atriasoft.ege.postprocess.PostProcessMask;
import org.atriasoft.ege.postprocess.PostProcessResources;
import org.atriasoft.ege.render.PassContext;
import org.atriasoft.ege.render.Phase;
import org.atriasoft.ege.render.SceneView;
import org.atriasoft.ege.render.ScenePass;
import org.atriasoft.ege.render.ScenePasses;
import org.atriasoft.ege.render.Step;
import org.atriasoft.ege.render.TargetPool;
import org.atriasoft.ege.render.TargetSize;
import org.atriasoft.ege.render.TargetSpec;
import org.atriasoft.ege.render.ViewPass;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.RenderTarget;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Engine that renders post-process effects on entities, through gale's render API (lot R4.3e of gale/doc/RENDER_R4.md).
 * <p>
 * For each entity with a {@link ComponentPostProcess} that has effects, a mesh and a position:
 * <ol>
 *   <li><b>Ahead of the view</b> ({@code Phase.AHEAD}, by {@code Environement.renderAhead}): the entity's mesh silhouette (white
 *   on black, its own depth) is drawn into a target of the pool of the scene passes, one R8 target per <em>slot</em> and per view
 *   ({@code silhouette.<i>}, the size of the view): the slot is the rank of the entity in the list of those shown in the frame,
 *   so the targets are bounded by the number of entities shown at once, whichever entities they are;</li>
 *   <li><b>In the view</b> ({@link Step#OVERLAY}, after the components): each effect, in order, draws a full-screen quad that
 *   samples that silhouette as a pixel mask, into the pass of the view, which is never interrupted.</li>
 * </ol>
 * The programs, the quad and the pipelines are shared by all the entities ({@link PostProcessResources}). The targets of the slots
 * that are not used any more (fewer entities shown) go back to the pool ({@code destroyLater}) at the next {@code renderAhead};
 * all of them with {@link #release()}. A silhouette is drawn again in each frame and the effects sample it only when it was drawn
 * in the frame of the view: a target that was kept, or that the pass did not clear, is never read. An owner of a view that does
 * not call {@code renderAhead} for it, or that draws it without an open pass, has no effect (one warning per view): the
 * silhouettes cannot be drawn inside the pass of the view.
 * <p>
 * There is no fallback on the facade: it needed a framebuffer of its own and the end of the pass of the view. A build without the
 * native shaders draws no effect (one warning per program).
 *
 * @see ComponentPostProcess
 * @see PostProcessEffect
 * @see PostProcessResources
 */
public class EnginePostProcess extends Engine {
	/** Engine type identifier, must match {@link ComponentPostProcess#COMPONENT_NAME}. */
	public static final String ENGINE_NAME = "postprocess";
	private static final Logger LOGGER = LoggerFactory.getLogger(EnginePostProcess.class);

	private final Vector<ComponentPostProcess> components = new Vector<>();
	private final PostProcessResources resources = new PostProcessResources();
	/** The slot of each entity shown at the last {@code renderAhead} (by identity), the same for every view. */
	private final Map<ComponentPostProcess, Integer> slots = new IdentityHashMap<>();
	/** How many slots may hold a target: the ones above the number of entities shown go back to the pool. */
	private int madeSlots;
	/** The frame in which the silhouette of a slot was drawn for a view: an effect samples it in that frame only. */
	private final Map<Drawn, Long> drawn = new HashMap<>();
	/** The frame in which a view ran {@code renderAhead} up to the point of drawing silhouettes. */
	private final Map<String, Long> aheadFrames = new HashMap<>();
	/** What was already said, for each view: a flag for the engine would flip when two views alternate. */
	private final Set<Warned> warned = new HashSet<>();
	/** The view being drawn, set while {@link #render} runs as a step of the view. */
	private PassContext current;

	/** A silhouette: the slot, for a view. */
	private record Drawn(String view, int slot) {
	}

	private enum Problem {
		NO_PROJECTION, NO_SILHOUETTE, NO_PASS
	}

	/** One warning, for one view. */
	private record Warned(Problem problem, String view) {
	}

	public EnginePostProcess(final Environement env) {
		super(env);
	}

	/**
	 * The silhouettes are drawn ahead of the view, the effects over what the view drew, before what its owner draws after
	 * ({@link Step#OVERLAY}).
	 */
	@Override
	public void declare(final ScenePasses.Builder builder) {
		builder.add(new SilhouettePass());
		builder.view(ENGINE_NAME, Step.OVERLAY, context -> {
			// render(delta, camera) stays the entry of the effects (an engine of a caller may wrap it), the view it draws for is here
			this.current = context;
			try {
				render(context.deltaMilli(), context.camera());
			} finally {
				this.current = null;
			}
		});
	}

	/** The pass ahead of the view: the silhouettes. The engine makes its targets itself, as the shadow maps do. */
	private final class SilhouettePass implements ScenePass {
		@Override
		public String name() {
			return "postprocess.silhouettes";
		}

		@Override
		public Phase phase() {
			return Phase.AHEAD;
		}

		@Override
		public Step step() {
			return Step.OPAQUE;
		}

		@Override
		public List<String> reads() {
			return List.of();
		}

		/** Nothing declared: the targets are one per entity, which come and go (made by the engine, in the pool of the passes). */
		@Override
		public List<TargetSpec> writes() {
			return List.of();
		}

		@Override
		public boolean wanted(final SceneView view) {
			return true;
		}

		@Override
		public void record(final PassContext context) {
			renderSilhouettes(context);
		}
	}

	@Override
	public String getType() {
		return ENGINE_NAME;
	}

	@Override
	public void componentAdd(final Component ref) {
		if (ref instanceof ComponentPostProcess pp) {
			this.components.add(pp);
		}
	}

	@Override
	public void componentRemove(final Component ref) {
		this.components.remove(ref);
	}

	/** The components that have something to draw: effects, a mesh and a position. */
	private List<ComponentPostProcess> wanted() {
		final List<ComponentPostProcess> list = new ArrayList<>(this.components.size());
		for (final ComponentPostProcess pp : this.components) {
			if (pp.hasEffects() && pp.getMesh() != null && pp.getPosition() != null) {
				list.add(pp);
			}
		}
		return list;
	}

	/**
	 * The name of the target of a slot in the pool of the scene passes (one per view): the slot is the rank of an entity in the list
	 * of those shown, so the names, and the targets, do not grow with the entities that come and go.
	 *
	 * @param slot the rank, from 0
	 * @return {@code silhouette.<slot>}
	 */
	public static String silhouetteName(final int slot) {
		return "silhouette." + slot;
	}

	private static TargetSpec specOf(final int slot) {
		return new TargetSpec(EnginePostProcess.silhouetteName(slot), TextureFormat.R8, TargetSize.ofView(), 1, StoreOp.DONT_CARE);
	}

	/** Say it once for a view: false when it was said already. */
	private boolean firstWarning(final Problem problem, final String view) {
		return this.warned.add(new Warned(problem, view));
	}

	/**
	 * The size of the view the silhouettes are drawn for: the rectangle of the view when it is known, else the facade's viewport
	 * (the callers of the legacy {@code renderAhead} set it before, as {@code Ege3DSceneWidget} does; lot R4.3h gives the view its
	 * own). Null when there is none: a view of no pixel, or no facade to ask.
	 */
	private static PixelRect sizeOf(final SceneView view) {
		if (view.viewport() != null) {
			return view.viewport();
		}
		if (!SceneView.facadeUsable()) {
			return null;
		}
		return new PixelRect(0, 0, (int) OpenGL.getViewportSize().x(), (int) OpenGL.getViewportSize().y());
	}

	/** The silhouettes of the entities that have effects, drawn ahead of the view into the targets of the pool. */
	private void renderSilhouettes(final PassContext context) {
		final List<ComponentPostProcess> wanted = wanted();
		final ScenePasses passes = context.passes();
		this.slots.clear();
		for (int i = 0; i < wanted.size(); i++) {
			this.slots.put(wanted.get(i), i);
		}
		// give back the targets of the slots no entity takes any more (entities gone, or with no effect left: a turned-off post-process)
		for (int i = wanted.size(); i < this.madeSlots; i++) {
			passes.pool().drop(EnginePostProcess.silhouetteName(i));
		}
		this.drawn.keySet().removeIf(key -> key.slot() >= wanted.size());
		this.madeSlots = wanted.size();
		if (wanted.isEmpty() || context.device() == null || context.frame() == null) {
			return;
		}
		final long frameIndex = context.frame().index();
		final String viewName = context.view().name();
		this.aheadFrames.put(viewName, frameIndex);
		final PixelRect size = sizeOf(context.view());
		if (size == null || size.width() <= 0 || size.height() <= 0) {
			return;
		}
		final Matrix4f projection = context.view().projection() != null ? context.view().projection()
				: SceneView.fromFacade(viewName, context.camera()).projection();
		if (projection == null) {
			if (firstWarning(Problem.NO_PROJECTION, viewName)) {
				LOGGER.warn("The silhouettes of the post-process need the projection of the view {} and there is none: no effect", viewName);
			}
			return;
		}
		final TargetPool pool = passes.pool();
		final Matrix4f viewMatrix = context.camera().getConvertionMatrix();
		for (int slot = 0; slot < wanted.size(); slot++) {
			final ComponentPostProcess pp = wanted.get(slot);
			final ComponentMesh mesh = pp.getMesh();
			final TargetSpec spec = specOf(slot);
			pool.ensure(context.device(), frameIndex, spec, viewName, size.width(), size.height());
			final RenderTarget target = pool.target(spec.name(), viewName);
			if (target == null) {
				continue;
			}
			// the effects read a target that was drawn in this frame only: one made or kept without its pass is not cleared
			if (this.resources.silhouette(context.frame(), context.device(), target, projection, viewMatrix,
					pp.getPosition().getTransform().getOpenGLMatrix(), mesh.getMesh() == null ? null : mesh.getMesh().drawInfo())) {
				this.drawn.put(new Drawn(viewName, slot), frameIndex);
			}
		}
	}

	/** The effects, in the pass of the view: each entity's effects in order, over its silhouette of this frame. */
	private void renderEffects(final PassContext context) {
		if (context == null) {
			return;
		}
		final List<ComponentPostProcess> wanted = wanted();
		if (wanted.isEmpty()) {
			return;
		}
		final String viewName = context.view().name();
		final ViewPass pass = context.viewPass();
		if (pass == null) {
			if (firstWarning(Problem.NO_PASS, viewName)) {
				LOGGER.warn("The view {} has post-process effects but is drawn without an open pass: no effect drawn (open a ViewPass and pass it to Environement.render)",
						viewName);
			}
			return;
		}
		if (pass.isEmpty()) {
			return;
		}
		final Frame frame = context.frame();
		final Long index = frame == null ? null : frame.index();
		// renderAhead ran for this view in this frame: a silhouette it did not draw has its own reason (said where it is), not a missing call
		final boolean ahead = index != null && index.equals(this.aheadFrames.get(viewName));
		boolean missing = false;
		for (final ComponentPostProcess pp : wanted) {
			final Integer slot = this.slots.get(pp);
			RenderTarget target = null;
			if (slot != null && index != null && index.equals(this.drawn.get(new Drawn(viewName, slot)))) {
				target = context.target(EnginePostProcess.silhouetteName(slot));
			}
			if (target == null) {
				missing |= !ahead;
				continue;
			}
			final PostProcessMask mask = new PostProcessMask(pass, target.color(0),
					context.passes().generation(EnginePostProcess.silhouetteName(slot), context.view()), target.width(), target.height());
			for (final PostProcessEffect effect : pp.getEffects()) {
				effect.render(this.resources, mask);
			}
		}
		if (missing && firstWarning(Problem.NO_SILHOUETTE, viewName)) {
			LOGGER.warn("The view {} has post-process effects but no silhouette: call Environement.renderAhead for it before opening its pass (no effect drawn)",
					viewName);
		}
	}

	/**
	 * Give what the effects hold on the device back ({@code destroyLater}: the programs, the quad, the sets); the next frame
	 * that draws one makes them again. The targets of the silhouettes go with the pool of the scene passes
	 * ({@code Environement.release()}).
	 */
	public void release() {
		this.resources.release();
		this.slots.clear();
		this.drawn.clear();
		this.aheadFrames.clear();
		this.madeSlots = 0;
	}

	/**
	 * The effects, over the silhouettes drawn ahead of the view: called as the {@link Step#OVERLAY} step of the view
	 * ({@link #declare}); nothing outside of it (there is no view to draw for).
	 */
	@Override
	public void render(final long deltaMili, final Camera camera) {
		renderEffects(this.current);
	}

	@Override
	public void update(final long deltaMili) {
		// No update logic needed for post-process effects
	}

	@Override
	public void renderDebug(final long deltaMili, final Camera camera) {
		// No debug rendering for post-process
	}
}
