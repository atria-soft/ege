package org.atriasoft.ege.render;

/** The size of a target of {@link ScenePasses}: fixed (the shadow maps) or the size of the view that uses it. */
public sealed interface TargetSize permits TargetSize.Fixed, TargetSize.OfView {
	/**
	 * A size given in pixels.
	 * @param width width, above 0
	 * @param height height, above 0
	 */
	record Fixed(int width, int height) implements TargetSize {
		public Fixed {
			if (width <= 0 || height <= 0) {
				throw new IllegalArgumentException("a fixed target size is above 0: " + width + "x" + height);
			}
		}
	}

	/** The size of the rectangle of the view: one target per view name. */
	record OfView() implements TargetSize {
	}

	/**
	 * A fixed size.
	 * @param width width, above 0
	 * @param height height, above 0
	 * @return the size
	 */
	static TargetSize fixed(final int width, final int height) {
		return new Fixed(width, height);
	}

	/**
	 * The size of the view.
	 * @return the size
	 */
	static TargetSize ofView() {
		return new OfView();
	}
}
