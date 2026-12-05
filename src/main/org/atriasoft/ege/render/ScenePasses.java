package org.atriasoft.ege.render;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

import org.atriasoft.gale.Gale;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderTarget;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The minimal frame graph of an ege scene (gale/doc/RENDER_R4.md section 3.1): the passes its engines declared once, run in
 * each frame of each view, in three phases.
 * <ol>
 * <li>{@link Phase#AHEAD}, by {@link #renderAhead}: off screen, before the view opens (the shadow maps; the silhouettes of the
 * post-process in lot R4.3e). It sizes the targets the wanted passes write first;</li>
 * <li>{@link Phase#VIEW}, by {@link #renderView}: the steps of the one {@link ViewPass} of the view, in the order of {@link Step}
 * and, inside a step, of declaration. Nothing is sorted by cost or state, nothing eliminated but what {@link ScenePass#wanted}
 * refuses;</li>
 * <li>{@link Phase#AFTER}, by {@link #renderAfter}: what reads the finished view (dementia's fog, lot R4.5). Not run by
 * {@link #renderView}: the owner of the view still draws after the steps (its {@code onDrawScene}, the combat and obstacles of
 * dementia), and the view is finished once those are drawn. The owner calls {@code renderAfter} when its own draws are done;
 * a pass that needs the view resolved closes the pass of the view itself ({@link ViewPass#close()} is idempotent).</li>
 * </ol>
 * {@link #renderAhead} and {@link #renderView} pair per view: the shadow maps of the engines are one set (a second view's
 * {@code renderAhead} would overwrite the first one's), so a {@code renderAhead} of another view while one waits for its
 * {@code renderView} in the same frame is refused ({@link IllegalStateException}); a view that is drawn without
 * {@code renderAhead} (an inset: its maps are drawn in its view) does not take part.
 * The graph is checked when it is built ({@link Builder#build()}): a name read was written by a pass of an earlier phase or by an
 * earlier pass of {@link Phase#AHEAD}; only the {@link Phase#AFTER} passes read the finished view ({@link #VIEW_COLOR}); a pass of
 * {@link Phase#VIEW} writes the view alone (no named target: a view never reads a target of itself, which gale refuses at the draw
 * too); a target is written by one pass. R4.3a wraps the engines as they are: each declares its {@code render(delta, camera)} as a
 * legacy step, nothing changes place; each sub-lot after it replaces one. Rendering thread only.
 */
public final class ScenePasses {
	private static final Logger LOGGER = LoggerFactory.getLogger(ScenePasses.class);
	/** The name of the finished view, readable by the passes of {@link Phase#AFTER} only. */
	public static final String VIEW_COLOR = "view";

	private final List<ScenePass> passes;
	private final Map<String, TargetSpec> specs = new HashMap<>();
	private final TargetPool pool = new TargetPool();
	/** The view whose {@link #renderAhead} waits for its {@link #renderView}, null when none does. */
	/** The steps of {@code AHEAD} that failed: logged once each. */
	private final Set<String> failedAhead = new HashSet<>();
	/** The engines named by the options of a view that declare no step: logged once each. */
	private final Set<String> warnedEngines = new HashSet<>();
	private String aheadView;
	/** The frame the waiting {@link #renderAhead} was made in: one of an earlier frame is forgotten. */
	private long aheadFrame;

	private ScenePasses(final List<ScenePass> passes) {
		this.passes = passes;
		for (final ScenePass pass : passes) {
			for (final TargetSpec spec : pass.writes()) {
				this.specs.put(spec.name(), spec);
			}
		}
	}

	/** The declaration of the passes, in order. */
	public static final class Builder {
		private final List<ScenePass> passes = new ArrayList<>();

		/**
		 * Declare a pass.
		 * @param pass the pass
		 * @return this builder
		 */
		public Builder add(final ScenePass pass) {
			this.passes.add(pass);
			return this;
		}

		/**
		 * Declare a pass of {@link Phase#AHEAD} that reads and writes nothing named, always wanted.
		 * @param name the name
		 * @param record what it records
		 * @return this builder
		 */
		public Builder ahead(final String name, final Consumer<PassContext> record) {
			return add(new Simple(name, Phase.AHEAD, Step.OPAQUE, List.of(), List.of(), view -> true, record));
		}

		/**
		 * Declare a step of the view, always wanted, that reads and writes nothing named.
		 * @param name the name
		 * @param step where it goes among the draws of the view
		 * @param record what it records
		 * @return this builder
		 */
		public Builder view(final String name, final Step step, final Consumer<PassContext> record) {
			return add(new Simple(name, Phase.VIEW, step, List.of(), List.of(), view -> true, record));
		}

		/**
		 * Declare a pass of {@link Phase#AFTER}, always wanted, that reads the finished view.
		 * @param name the name
		 * @param record what it records
		 * @return this builder
		 */
		public Builder after(final String name, final Consumer<PassContext> record) {
			return add(new Simple(name, Phase.AFTER, Step.OPAQUE, List.of(ScenePasses.VIEW_COLOR), List.of(), view -> true, record));
		}

		/**
		 * Check the graph and make it.
		 * @return the graph
		 * @throws IllegalArgumentException when a pass reads what no earlier pass wrote, a view pass writes a target or reads a
		 *             target of the view, a name is written twice, or a pass has no name or no phase
		 */
		public ScenePasses build() {
			ScenePasses.validate(this.passes);
			return new ScenePasses(List.copyOf(this.passes));
		}
	}

	/** A pass made of lambdas. */
	private record Simple(String name, Phase phase, Step step, List<String> reads, List<TargetSpec> writes, Predicate<SceneView> wantedBy,
			Consumer<PassContext> recorder) implements ScenePass {
		@Override
		public boolean wanted(final SceneView view) {
			return this.wantedBy.test(view);
		}

		@Override
		public void record(final PassContext context) {
			this.recorder.accept(context);
		}
	}

	/**
	 * A pass made of a name, a phase, the targets it reads and writes and what it records.
	 * @param name the name
	 * @param phase when it runs
	 * @param step where it goes in the view (VIEW only)
	 * @param reads the names it samples
	 * @param writes the targets it writes
	 * @param wanted whether it has something to record for a view
	 * @param record what it records
	 * @return the pass
	 */
	public static ScenePass pass(final String name, final Phase phase, final Step step, final List<String> reads, final List<TargetSpec> writes,
			final Predicate<SceneView> wanted, final Consumer<PassContext> record) {
		return new Simple(name, phase, step, List.copyOf(reads), List.copyOf(writes), wanted, record);
	}

	private static void validate(final List<ScenePass> passes) {
		final Set<String> names = new HashSet<>();
		final Map<String, Phase> writtenIn = new HashMap<>();
		for (final ScenePass pass : passes) {
			if (pass.name() == null || pass.name().isEmpty() || pass.phase() == null) {
				throw new IllegalArgumentException("a pass has a name and a phase");
			}
			if (!names.add(pass.name())) {
				throw new IllegalArgumentException("the pass " + pass.name() + " is declared twice");
			}
			for (final String read : pass.reads()) {
				if (ScenePasses.VIEW_COLOR.equals(read)) {
					if (pass.phase() != Phase.AFTER) {
						throw new IllegalArgumentException("the pass " + pass.name() + " (" + pass.phase() + ") reads the finished view: only the AFTER passes may");
					}
					continue;
				}
				final Phase written = writtenIn.get(read);
				if (written == null) {
					throw new IllegalArgumentException("the pass " + pass.name() + " reads " + read + ", which no earlier pass writes");
				}
				if (written.ordinal() > pass.phase().ordinal() || written == pass.phase() && written != Phase.AHEAD) {
					throw new IllegalArgumentException("the pass " + pass.name() + " (" + pass.phase() + ") reads " + read + ", written in the phase " + written
							+ ": only a pass of an earlier phase, or an earlier AHEAD pass, may be read");
				}
			}
			if (pass.phase() == Phase.VIEW && !pass.writes().isEmpty()) {
				throw new IllegalArgumentException("the pass " + pass.name() + " is in the view phase: it writes the view alone, not named targets");
			}
			for (final TargetSpec spec : pass.writes()) {
				if (writtenIn.put(spec.name(), pass.phase()) != null) {
					throw new IllegalArgumentException("the target " + spec.name() + " is written by two passes");
				}
			}
		}
	}

	/**
	 * The passes in the order they were declared.
	 * @return the passes
	 */
	public List<ScenePass> passes() {
		return Collections.unmodifiableList(this.passes);
	}

	/**
	 * The spec of a target a pass writes.
	 * @param name the name
	 * @return the spec, null for an unknown name
	 */
	public TargetSpec spec(final String name) {
		return this.specs.get(name);
	}

	/**
	 * The pool of the targets.
	 * @return the pool
	 */
	public TargetPool pool() {
		return this.pool;
	}

	/**
	 * The target of a name for a view.
	 * @param name the name given by a {@link TargetSpec}
	 * @param view the view
	 * @return the target, null when it was not made
	 */
	public RenderTarget target(final String name, final SceneView view) {
		return this.pool.target(name, view.name());
	}

	/**
	 * The generation of a target for a view: it changes when the target's textures were made again.
	 * @param name the name given by a {@link TargetSpec}
	 * @param view the view
	 * @return the generation, 0 when there is no such target
	 */
	public long generation(final String name, final SceneView view) {
		return this.pool.generation(name, view.name());
	}

	/**
	 * {@link #renderAhead(RenderDevice, Frame, SceneView, long)} in the frame gale is drawing.
	 * @param view the view about to be drawn
	 * @param deltaMilli the time since the last render
	 */
	public void renderAhead(final SceneView view, final long deltaMilli) {
		final GaleContext context = Gale.getContext();
		renderAhead(context == null ? null : context.getRenderDevice(), context == null ? null : context.getFrame(), view, deltaMilli);
	}

	/**
	 * Size the targets of the wanted passes for the view (nothing made again when the size did not change; a view of no pixel
	 * is ignored), give back those of the views absent for a while, then record the {@link Phase#AHEAD} passes. Outside a frame
	 * ({@code device} or {@code frame} null) the targets are left alone and the passes are recorded all the same: a pass of
	 * the render API draws nothing there, a legacy one does what it did.
	 * @param device the device of the frame, null outside a frame
	 * @param frame the frame being drawn, null outside one
	 * @param view the view about to be drawn
	 * @param deltaMilli the time since the last render
	 * @throws IllegalStateException when another view of this frame ran its {@code renderAhead} and has not drawn its
	 *             {@link #renderView} yet: the two share the maps of the shadow engine, pair them per view
	 */
	public void renderAhead(final RenderDevice device, final Frame frame, final SceneView view, final long deltaMilli) {
		final boolean inFrame = device != null && frame != null;
		if (inFrame) {
			if (this.aheadView != null && this.aheadFrame == frame.index() && !this.aheadView.equals(view.name())) {
				throw new IllegalStateException("renderAhead of the view " + view.name() + " while the view " + this.aheadView
						+ " has run its renderAhead and not its renderView in this frame: they share the shadow maps, pair renderAhead and renderView per view");
			}
			this.aheadView = view.name();
			this.aheadFrame = frame.index();
			this.pool.dropAbsent(frame.index());
		}
		for (final ScenePass pass : this.passes) {
			if (pass.phase() == Phase.VIEW || !pass.wanted(view)) {
				continue;
			}
			if (inFrame) {
				for (final TargetSpec spec : pass.writes()) {
					this.pool.ensure(device, frame.index(), spec, view.name(), view.viewport() == null ? 0 : view.viewport().width(),
							view.viewport() == null ? 0 : view.viewport().height());
				}
			}
		}
		final PassContext context = new PassContext(this, device, frame, view, null, deltaMilli);
		for (final ScenePass pass : this.passes) {
			if (pass.phase() == Phase.AHEAD && pass.wanted(view)) {
				// outside any pass of the view: a step that fails does not stop the others (one error logged per step)
				try {
					pass.record(context);
				} catch (final RuntimeException e) {
					if (this.failedAhead.add(pass.name())) {
						LOGGER.error("The step {} of the scene passes failed, the others still run (not logged again for this step)", pass.name(), e);
					}
				}
			}
		}
	}

	/**
	 * {@link #renderView(RenderDevice, Frame, SceneView, ViewPass, long)} in the frame gale is drawing.
	 * @param view the view being drawn
	 * @param pass the open pass of the view, null for none (the legacy overloads without a pass)
	 * @param deltaMilli the time since the last render
	 */
	public void renderView(final SceneView view, final ViewPass pass, final long deltaMilli) {
		renderView(view, pass, deltaMilli, RenderOptions.ALL);
	}

	/**
	 * {@link #renderView(RenderDevice, Frame, SceneView, ViewPass, long, RenderOptions)} in the frame gale is drawing.
	 * @param view the view being drawn
	 * @param pass the open pass of the view, null for none
	 * @param deltaMilli the time since the last render
	 * @param options which engines draw
	 */
	public void renderView(final SceneView view, final ViewPass pass, final long deltaMilli, final RenderOptions options) {
		final GaleContext context = Gale.getContext();
		renderView(context == null ? null : context.getRenderDevice(), context == null ? null : context.getFrame(), view, pass, deltaMilli, options);
	}

	/**
	 * Record the steps of the {@link Phase#VIEW} phase into the open pass of the view, in the order of {@link Step} (the order of
	 * declaration inside a step). The {@link Phase#AFTER} passes do not run here: the owner of the view draws after the steps
	 * and calls {@link #renderAfter} when it is done. Pairs with the {@link #renderAhead} of the same view.
	 * @param device the device of the frame, null outside a frame
	 * @param frame the frame being drawn, null outside one
	 * @param view the view being drawn
	 * @param pass the open pass of the view, null for none
	 * @param deltaMilli the time since the last render
	 */
	public void renderView(final RenderDevice device, final Frame frame, final SceneView view, final ViewPass pass, final long deltaMilli) {
		renderView(device, frame, view, pass, deltaMilli, RenderOptions.ALL);
	}

	/**
	 * {@link #renderView(RenderDevice, Frame, SceneView, ViewPass, long)} for the steps of the engines the options name: a view
	 * drawn without {@code renderAhead} (dementia's insets) takes no part in the pair, the others do as before.
	 * @param device the device of the frame, null outside a frame
	 * @param frame the frame being drawn, null outside one
	 * @param view the view being drawn
	 * @param pass the open pass of the view, null for none
	 * @param deltaMilli the time since the last render
	 * @param options which engines draw (the steps of the others are skipped)
	 */
	public void renderView(final RenderDevice device, final Frame frame, final SceneView view, final ViewPass pass, final long deltaMilli,
			final RenderOptions options) {
		if (this.aheadView != null && this.aheadView.equals(view.name())) {
			// the maps drawn ahead are this view's: it is paired
			this.aheadView = null;
		}
		final PassContext context = new PassContext(this, device, frame, view, pass, deltaMilli);
		warnUnknownEngines(options);
		final List<ScenePass> steps = new ArrayList<>();
		for (final ScenePass candidate : this.passes) {
			if (candidate.phase() == Phase.VIEW && options.wants(candidate.name())) {
				steps.add(candidate);
			}
		}
		// a stable sort: the declaration order is kept inside a step
		steps.sort(Comparator.comparing(ScenePass::step));
		for (final ScenePass step : steps) {
			if (step.wanted(view)) {
				step.record(context);
			}
		}
	}

	/** A name of the options that no step of the view carries is a typo: nothing would be drawn for it, say so once. */
	private void warnUnknownEngines(final RenderOptions options) {
		if (options.engineNames() == null) {
			return;
		}
		for (final String name : options.engineNames()) {
			if (this.passes.stream().noneMatch(candidate -> candidate.phase() == Phase.VIEW && candidate.name().equals(name))
					&& this.warnedEngines.add(name)) {
				LOGGER.warn("The view is asked to draw the engine '{}', which declares no step of the view: nothing is drawn for it", name);
			}
		}
	}

	/**
	 * {@link #renderAfter(RenderDevice, Frame, SceneView, ViewPass, long)} in the frame gale is drawing.
	 * @param view the view being drawn
	 * @param pass the pass of the view, null for none
	 * @param deltaMilli the time since the last render
	 */
	public void renderAfter(final SceneView view, final ViewPass pass, final long deltaMilli) {
		final GaleContext context = Gale.getContext();
		renderAfter(context == null ? null : context.getRenderDevice(), context == null ? null : context.getFrame(), view, pass, deltaMilli);
	}

	/**
	 * Record the {@link Phase#AFTER} passes, which read the finished view: the owner of the view calls it once its own draws
	 * (after {@link #renderView}) are done. A pass that needs the view resolved closes {@code pass} itself.
	 * @param device the device of the frame, null outside a frame
	 * @param frame the frame being drawn, null outside one
	 * @param view the view that was drawn
	 * @param pass the pass of the view, null for none
	 * @param deltaMilli the time since the last render
	 */
	public void renderAfter(final RenderDevice device, final Frame frame, final SceneView view, final ViewPass pass, final long deltaMilli) {
		final PassContext context = new PassContext(this, device, frame, view, pass, deltaMilli);
		for (final ScenePass after : this.passes) {
			if (after.phase() == Phase.AFTER && after.wanted(view)) {
				after.record(context);
			}
		}
	}

	/** Give every target back ({@code destroyLater}). The graph can be used again: the targets are made at the next {@link #renderAhead}. */
	public void release() {
		this.aheadView = null;
		this.pool.release();
		LOGGER.debug("Scene passes released");
	}
}
