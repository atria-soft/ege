package org.atriasoft.ege.postprocess;

import org.atriasoft.etk.Color;

/**
 * Additive color overlay that brightens the entity's visible pixels.
 * <p>
 * Adds color to the existing framebuffer content inside the entity silhouette
 * using additive blending (SRC_ALPHA, GL_ONE). This preserves the original
 * mesh colors while making them brighter.
 * <p>
 * Use this for glow, selection highlight, or power-up effects.
 * <p>
 * Example usage:
 * <pre>{@code
 * // Subtle white glow
 * new AdditiveOverlayEffect(new Color(1, 1, 1, 0.2f))
 * }</pre>
 *
 * @see PostProcessEffect
 * @see PostProcessResources
 */
public class AdditiveOverlayEffect implements PostProcessEffect {
	private Color color;

	/**
	 * Create an additive overlay effect.
	 *
	 * @param color Additive color (alpha controls intensity, RGB adds to existing colors)
	 */
	public AdditiveOverlayEffect(final Color color) {
		this.color = color;
	}

	/** @return The additive color */
	public Color getColor() {
		return this.color;
	}

	/**
	 * Set the additive color.
	 * @param color New additive color
	 */
	public void setColor(final Color color) {
		this.color = color;
	}

	@Override
	public void render(final PostProcessResources resources, final PostProcessMask mask) {
		resources.overlay(mask, this.color, true);
	}
}
