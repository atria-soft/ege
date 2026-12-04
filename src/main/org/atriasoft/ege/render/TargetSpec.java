package org.atriasoft.ege.render;

import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureFormat;

/**
 * A target a pass of {@link ScenePasses} writes, named so that the passes that read it find it: the pool of
 * {@link ScenePasses} makes, resizes and gives it back.
 *
 * @param name the name, unique among the passes of a {@code ScenePasses}
 * @param format a depth format makes a depth-only target (the shadow maps); a colour format a colour target with a depth
 *            attachment (the best the device has: {@code DEPTH24}, else {@code DEPTH32F})
 * @param size fixed or the size of the view
 * @param samples the sample count, 1 for a target that is sampled afterwards
 * @param depthStore what the pass does with the depth of a colour target ({@link StoreOp#DONT_CARE} when nobody reads it
 *            afterwards: the silhouettes); the depth of a depth-only target is what it is for, the pass stores it
 */
public record TargetSpec(String name, TextureFormat format, TargetSize size, int samples, StoreOp depthStore) {
	public TargetSpec {
		if (name == null || name.isEmpty()) {
			throw new IllegalArgumentException("a target has a name");
		}
		if (format == null || size == null || depthStore == null) {
			throw new IllegalArgumentException("target " + name + ": a format, a size and a depth store are needed");
		}
		if (samples < 1) {
			throw new IllegalArgumentException("target " + name + ": at least one sample");
		}
	}
}
