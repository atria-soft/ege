package org.atriasoft.ege.lab;

/**
 * The four views of a lab ({@link LabView#setFourViews}): the 3D area cut in
 * four quarters, a line of {@value #GAP} pixel between them. Top left the view
 * from above, top right the free camera, bottom left the view from the front,
 * bottom right the view from the left side. Pixels from the bottom left corner
 * of the view, y up (as OpenGL and the pointer of the view count them).
 */
final class LabQuad {

	/** The width of the line between two quarters, pixels. */
	static final int GAP = 1;

	/** A quarter of the view, and its name shown in a corner. */
	enum Pane {
		TOP("Top"), FREE("Free"), FRONT("Front"), LEFT("Left");

		private final String title;

		Pane(final String title) {
			this.title = title;
		}

		/** The name shown in a corner of the quarter. */
		String title() {
			return this.title;
		}

		/** Whether the quarter is on the left half of the view. */
		boolean onLeft() {
			return this == TOP || this == FRONT;
		}

		/** Whether the quarter is on the upper half of the view. */
		boolean onTop() {
			return this == TOP || this == FREE;
		}
	}

	/** A rectangle of pixels: its bottom left corner, its size. */
	record Rect(int x, int y, int width, int height) {

		/** Whether the pixel {@code (px, py)} is in it. */
		boolean contains(final float px, final float py) {
			return px >= this.x && px < this.x + this.width && py >= this.y && py < this.y + this.height;
		}

		/** The width over the height (1 when it has no height). */
		float aspect() {
			return this.height > 0 ? (float) this.width / this.height : 1.0f;
		}
	}

	private LabQuad() {}

	/** The width of the left quarters in a view {@code width} pixels wide (the right ones take what is left). */
	static int leftWidth(final int width) {
		return Math.max(0, (width - GAP) / 2);
	}

	/** The height of the lower quarters in a view {@code height} pixels high. */
	static int lowerHeight(final int height) {
		return Math.max(0, (height - GAP) / 2);
	}

	/** Where {@code pane} lies in a view of {@code width} by {@code height} pixels. */
	static Rect rect(final Pane pane, final int width, final int height) {
		final int left = leftWidth(width);
		final int lower = lowerHeight(height);
		final int x = pane.onLeft() ? 0 : left + GAP;
		final int w = pane.onLeft() ? left : Math.max(0, width - left - GAP);
		final int y = pane.onTop() ? lower + GAP : 0;
		final int h = pane.onTop() ? Math.max(0, height - lower - GAP) : lower;
		return new Rect(x, y, w, h);
	}

	/**
	 * The quarter under the pixel {@code (x, y)} of a view of {@code width} by {@code height} pixels: a pixel of the
	 * lines between them goes to the quarter right of it, above it; one out of the view to the nearest.
	 */
	static Pane at(final float x, final float y, final int width, final int height) {
		final boolean onLeft = x < leftWidth(width);
		final boolean onTop = y >= lowerHeight(height);
		if (onTop) {
			return onLeft ? Pane.TOP : Pane.FREE;
		}
		return onLeft ? Pane.FRONT : Pane.LEFT;
	}
}
