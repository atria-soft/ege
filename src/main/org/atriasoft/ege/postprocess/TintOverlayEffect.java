package org.atriasoft.ege.postprocess;

import org.atriasoft.etk.Color;

/**
 * Transparent color overlay on the entity's visible pixels.
 * <p>
 * Applies a uniform tint color to all pixels inside the entity silhouette
 * using standard alpha blending (SRC_ALPHA, ONE_MINUS_SRC_ALPHA).
 * The alpha channel of the color controls the tint intensity.
 * <p>
 * Use this for selection dimming, damage flash, or status coloring.
 * <p>
 * Example usage:
 * <pre>{@code
 * // Semi-transparent red tint
 * new TintOverlayEffect(new Color(1, 0, 0, 0.3f))
 * }</pre>
 *
 * @see PostProcessEffect
 * @see PostProcessResources
 */
public class TintOverlayEffect implements PostProcessEffect {
	private Color color;

	/**
	 * Create a tint overlay effect.
	 *
	 * @param color Tint color (alpha controls intensity, e.g. 0.3 = 30% tint)
	 */
	public TintOverlayEffect(final Color color) {
		this.color = color;
	}

	/** @return The tint color */
	public Color getColor() {
		return this.color;
	}

	/**
	 * Set the tint color.
	 * @param color New tint color
	 */
	public void setColor(final Color color) {
		this.color = color;
	}

	@Override
	public void render(final PostProcessResources resources, final PostProcessMask mask) {
		resources.overlay(mask, this.color, false);
	}
}
