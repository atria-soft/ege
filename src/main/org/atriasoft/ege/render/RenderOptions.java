package org.atriasoft.ege.render;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

import org.atriasoft.ege.engines.EngineShadow;

/**
 * What a caller asks of one draw of a view (lot R4.4a of gale/doc/RENDER_R4_GAME.md): which engines draw, and whether the view
 * sees shadows. dementia's insets (the side and top views of the shooting range) draw the sky and the components, nothing else,
 * and without shadows: before, they called the two engines one by one and switched the sun off and on around them; now they say
 * it to {@link org.atriasoft.ege.Environement#render(long, SceneView, ViewPass, RenderOptions)}.
 * <ul>
 * <li>{@link #engines}: the engines whose steps run, by name ({@code Engine.getType()}: {@code EngineSkybox.ENGINE_NAME},
 * {@code EngineRender.ENGINE_NAME}, the type of an engine of the caller); their steps keep the order of the view (by
 * {@link Step}, then by declaration). The default runs them all.</li>
 * <li>{@link #withoutShadows}: the set 0 of the view is written as {@link ViewSet0.Shadows#none()} says (the 12 dummy maps, zero
 * casters: every receiver sees everything lit, the same arithmetic as with a sun that casts nothing), and the components do not
 * get the shadow engine ({@code RenderContext.getEngineShadow()} is null), and the view step of the shadow engine does not run
 * ({@link #wants} says no, whatever the engines named): the maps of the main view are left as they are. A facade fallback of a
 * component gets no engine either: it writes zero casters, never the main view's maps.</li>
 * </ul>
 * A view drawn this way has no {@code renderAhead}: it does not enter the pair of {@link ScenePasses} (its maps would be the
 * main view's, which it does not use), it draws with the dummy map the {@code renderAhead} of the main view made earlier in the
 * frame. Immutable.
 */
public final class RenderOptions {
	/** Every engine draws, with the shadows of the view: what {@code render(delta, view, pass)} does. */
	public static final RenderOptions ALL = new RenderOptions(null, true);

	/** The names of the engines that draw, null for all of them. */
	private final Set<String> engines;
	private final boolean shadows;

	private RenderOptions(final Set<String> engines, final boolean shadows) {
		this.engines = engines;
		this.shadows = shadows;
	}

	/**
	 * Only these engines draw.
	 * @param names the types of the engines ({@code Engine.getType()}), at least one
	 * @return the options, with the shadows of the view
	 * @throws IllegalArgumentException without a name, or with a null one (a name given twice counts once)
	 */
	public static RenderOptions engines(final String... names) {
		if (names == null || names.length == 0) {
			throw new IllegalArgumentException("a view that draws no engine draws nothing: name at least one");
		}
		final Set<String> copy = new LinkedHashSet<>();
		for (final String name : names) {
			if (name == null) {
				throw new IllegalArgumentException("a null engine name in the options of a view: name the engines by Engine.getType()");
			}
			copy.add(name);
		}
		return new RenderOptions(Collections.unmodifiableSet(copy), true);
	}

	/**
	 * The same options, for a view that sees no shadow.
	 * @return the options
	 */
	public RenderOptions withoutShadows() {
		return new RenderOptions(this.engines, false);
	}

	/**
	 * Whether the steps of an engine run.
	 * @param engine the type of the engine
	 * @return false when the options name other engines only, and for the shadow engine of a view without shadows (its view step
	 *         would draw or refit the maps for the camera of the view inside the open pass, and take the maps the main view
	 *         drew ahead: such a view never touches them)
	 */
	public boolean wants(final String engine) {
		if (!this.shadows && EngineShadow.ENGINE_NAME.equals(engine)) {
			return false;
		}
		return this.engines == null || this.engines.contains(engine);
	}

	/**
	 * The engines that draw.
	 * @return their names, null for all of them
	 */
	public Set<String> engineNames() {
		return this.engines;
	}

	/**
	 * Whether the view sees the shadows of the shadow engine.
	 * @return false for a view without shadows
	 */
	public boolean shadows() {
		return this.shadows;
	}

	@Override
	public String toString() {
		return "RenderOptions[engines=" + (this.engines == null ? "all" : new java.util.TreeSet<>(this.engines)) + ", shadows=" + this.shadows + "]";
	}
}
