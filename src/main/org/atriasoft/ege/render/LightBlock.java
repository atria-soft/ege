package org.atriasoft.ege.render;

import org.atriasoft.ege.Light;
import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.UniformRef;

/**
 * The lights of one draw, written into the {@code Draw} block (set 2) of a program: {@code in_lights[8]}, the struct
 * {@code Light} of {@code ege:lights.glsl} (80 bytes in std140). Each name is resolved once through the reflection of the
 * program ({@link DrawBinder#ref}); a member the program does not declare (a legacy shader without {@code radius}) is
 * ignored (the {@code range} of a program that has only {@code radius}, as well). The values are those the old facade's {@code LightRender} gave its uniforms: a light the entity does not have has no
 * colour, no direction and an attenuation of 1. Rendering thread only.
 */
public final class LightBlock {
	/** The lights of the programs of ege ({@code ege:lights.glsl}). */
	public static final int LIGHTS = 8;
	/** What a light the entity does not have gets: an attenuation of one, nothing else. */
	private static final Vector3f NO_ATTENUATION = new Vector3f(1, 0, 0);

	private final UniformData data;
	private final UniformRef[] color = new UniformRef[LightBlock.LIGHTS];
	private final UniformRef[] position = new UniformRef[LightBlock.LIGHTS];
	private final UniformRef[] attenuation = new UniformRef[LightBlock.LIGHTS];
	private final UniformRef[] direction = new UniformRef[LightBlock.LIGHTS];
	private final UniformRef[] cutoffCos = new UniformRef[LightBlock.LIGHTS];
	private final UniformRef[] cutoffCosInner = new UniformRef[LightBlock.LIGHTS];
	private final UniformRef[] radius = new UniformRef[LightBlock.LIGHTS];
	private final UniformRef[] range = new UniformRef[LightBlock.LIGHTS];
	/** Whether the program declares any light at all. */
	private final boolean present;

	/**
	 * The writer of the lights of a program.
	 * @param binder the binder of the program
	 */
	public LightBlock(final DrawBinder binder) {
		this.data = binder.draw();
		boolean any = false;
		for (int i = 0; i < LightBlock.LIGHTS; i++) {
			final String light = "in_lights[" + i + "].";
			this.color[i] = binder.ref(light + "color");
			this.position[i] = binder.ref(light + "position");
			this.attenuation[i] = binder.ref(light + "attenuation");
			this.direction[i] = binder.ref(light + "direction");
			this.cutoffCos[i] = binder.ref(light + "cutoffCos");
			this.cutoffCosInner[i] = binder.ref(light + "cutoffCosInner");
			this.radius[i] = binder.ref(light + "radius");
			this.range[i] = binder.ref(light + "range");
			any |= !this.color[i].isAbsent() || !this.position[i].isAbsent();
		}
		this.present = any && this.data != null;
	}

	/**
	 * Whether the program has lights.
	 * @return false for a program without {@code in_lights}
	 */
	public boolean isPresent() {
		return this.present;
	}

	/**
	 * Write the lights of a draw.
	 * @param lights the lights near the entity, null entries for none; null for no engine of lights (nothing is written, as
	 *            the facade leaves its uniforms)
	 */
	public void write(final Light[] lights) {
		if (!this.present || lights == null) {
			return;
		}
		for (int i = 0; i < LightBlock.LIGHTS; i++) {
			final Light light = i < lights.length ? lights[i] : null;
			if (light != null) {
				this.data.set(this.position[i], light.getPositionDelta());
				this.data.set(this.color[i], light.getColor());
				this.data.set(this.attenuation[i], light.getAttenuation());
				this.data.set(this.direction[i], light.getDirection());
				this.data.set(this.cutoffCos[i], light.getCutoffCos());
				this.data.set(this.cutoffCosInner[i], light.getCutoffCosInner());
				this.data.set(this.radius[i], light.getRadius());
				this.data.set(this.range[i], light.getRange());
			} else {
				this.data.set(this.position[i], Vector3f.ZERO);
				this.data.set(this.color[i], Color.NONE);
				this.data.set(this.attenuation[i], LightBlock.NO_ATTENUATION);
				this.data.set(this.direction[i], Vector3f.ZERO);
				this.data.set(this.cutoffCos[i], 0f);
				this.data.set(this.cutoffCosInner[i], 0f);
				this.data.set(this.radius[i], 0f);
				this.data.set(this.range[i], 0f);
			}
		}
	}
}
