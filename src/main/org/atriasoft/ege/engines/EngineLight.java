package org.atriasoft.ege.engines;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Vector;
import java.util.concurrent.ConcurrentHashMap;

import org.atriasoft.ege.Component;
import org.atriasoft.ege.Engine;
import org.atriasoft.ege.Environement;
import org.atriasoft.ege.Light;
import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.geometry.AABB;
import org.atriasoft.ege.components.ComponentLight;
import org.atriasoft.ege.components.ComponentLightSun;
import org.atriasoft.etk.math.Vector3f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class EngineLight extends Engine {
	static final Logger LOGGER = LoggerFactory.getLogger(EngineLight.class);
	public static final String ENGINE_NAME = "light";
	/** Lights a shader receives at most (MAX_LIGHT_NUMBER of the shaders). */
	public static final int MAX_LIGHTS = 8;
	/** Default reach of a local light, metres (the former hard-coded limit). */
	public static final float DEFAULT_LIGHT_RANGE = 50.0f;
	private final Vector<ComponentLight> componentLights = new Vector<>();
	private float lightRange = DEFAULT_LIGHT_RANGE;
	/** Reach of the local lights given one of their own ({@link #setLightRange(ComponentLight, float)}), metres. */
	private final Map<ComponentLight, Float> ownRanges = new ConcurrentHashMap<>();
	private final Vector<ComponentLightSun> componentSuns = new Vector<>();
	
	public EngineLight(final Environement env) {
		super(env);
		// TODO Auto-generated constructor stub
	}
	
	@Override
	public void componentRemove(final Component ref) {
		this.componentLights.remove(ref);
		this.componentSuns.remove(ref);
		if (ref instanceof final ComponentLight light) {
			this.ownRanges.remove(light);
		}
	}
	
	@Override
	public void componentAdd(final Component ref) {
		if (ref instanceof final ComponentLightSun refTyped) {
			this.componentSuns.add(refTyped);
			return;
		}
		if (ref instanceof final ComponentLight refTyped) {
			this.componentLights.add(refTyped);
		}
	}
	
	@Override
	public void update(final long deltaMili) {
		// nothing to do ...
	}
	
	@Override
	public void render(final long deltaMili, final Camera camera) {
		// nothing to do ...
	}
	
	@Override
	public void renderDebug(final long deltaMili, final Camera camera) {
		// nothing to do ...
	}
	
	@Override
	public String getType() {
		// TODO Auto-generated method stub
		return EngineLight.ENGINE_NAME;
	}
	
	/**
	 * Distance beyond which a local light without a range of its own is not
	 * given to a drawn object, metres.
	 */
	public float getLightRange() {
		return this.lightRange;
	}

	/**
	 * Set how far a local light without a range of its own reaches when
	 * choosing the lights of a drawn object (see {@link #getNearest}).
	 *
	 * @param range metres, must be positive
	 */
	public void setLightRange(final float range) {
		if (!(range > 0.0f)) {
			throw new IllegalArgumentException("light range must be positive: " + range);
		}
		this.lightRange = range;
	}

	/**
	 * Give {@code light} a reach of its own when choosing the lights of a
	 * drawn object, instead of {@link #getLightRange()}: the other lights
	 * keep theirs. Forgotten when the light leaves the engine.
	 *
	 * @param light a local light of this engine (or about to be added)
	 * @param range metres, must be positive
	 */
	public void setLightRange(final ComponentLight light, final float range) {
		if (!(range > 0.0f)) {
			throw new IllegalArgumentException("light range must be positive: " + range);
		}
		this.ownRanges.put(light, range);
	}

	/**
	 * How far {@code light} reaches when choosing the lights of a drawn
	 * object, and the {@code range} the shader of the terrain reads: the range
	 * the lamp itself carries ({@link Light#getRange()}, when it has one:
	 * above 0), else the one given to it here
	 * ({@link #setLightRange(ComponentLight, float)}), else {@link #getLightRange()}.
	 */
	public float getLightRange(final ComponentLight light) {
		final float lamp = light.getLight().getRange();
		if (lamp > 0.0f) {
			return lamp;
		}
		final Float own = this.ownRanges.get(light);
		return own != null ? own : this.lightRange;
	}

	/**
	 * Lights of an object drawn around {@code position}: every sun first, then
	 * the local lights within reach of it ({@link #getLightRange(ComponentLight)}),
	 * NEAREST FIRST, up to {@link #MAX_LIGHTS} in all (unused slots stay
	 * {@code null}).
	 * <p>
	 * Safe to call from several threads or while another call runs: the work
	 * arrays are local to the call. It allocates the returned array, one
	 * {@link Light} per slot used, a few small work arrays, and one position
	 * per local light examined ({@link ComponentLight#getPosition()}).
	 *
	 * @param position reference point of the drawn object (its centre)
	 */
	public Light[] getNearest(final Vector3f position) {
		return pick(position.x(), position.y(), position.z(), position.x(), position.y(), position.z());
	}

	/**
	 * Same choice as {@link #getNearest(Vector3f)} for an object drawn inside a
	 * bounding box: a local light is kept when its distance to the BOX (zero
	 * inside it) is within its reach, and the nearest to the box come first.
	 * A large object (a terrain chunk) is no longer judged from its centre.
	 *
	 * @param box bounding box of the drawn object (position is its centre, size its half extents)
	 */
	public Light[] getNearest(final AABB box) {
		final Vector3f min = box.getMin();
		final Vector3f max = box.getMax();
		return pick(min.x(), min.y(), min.z(), max.x(), max.y(), max.z());
	}

	/** Distance from {@code value} to the segment [{@code min}, {@code max}], zero inside. */
	private static float beside(final float value, final float min, final float max) {
		if (value < min) {
			return min - value;
		}
		return value > max ? value - max : 0.0f;
	}

	/**
	 * Read-only view of the local lights (suns excluded), in the order they were
	 * added. Not a snapshot: it follows the engine, so iterate it from the thread
	 * that adds and removes components or copy it first.
	 */
	public List<ComponentLight> getLights() {
		return Collections.unmodifiableList(this.componentLights);
	}

	/** Read-only view of the suns, in the order they were added (see {@link #getLights()}). */
	public List<ComponentLightSun> getSuns() {
		return Collections.unmodifiableList(this.componentSuns);
	}

	/**
	 * Order of two candidate lights, negative when the first comes first: by distance to the box, then by
	 * distance to its centre, then by a stable key of the light itself (position, colour, attenuation), so that
	 * the lights kept do not depend on the order they were added in.
	 */
	private static int compare(final float distance1, final float centre1, final ComponentLight light1,
			final Vector3f where1, final float distance2, final float centre2, final ComponentLight light2,
			final Vector3f where2) {
		int order = Float.compare(distance1, distance2);
		if (order == 0) {
			order = Float.compare(centre1, centre2);
		}
		if (order == 0) {
			order = Float.compare(where1.x(), where2.x());
		}
		if (order == 0) {
			order = Float.compare(where1.y(), where2.y());
		}
		if (order == 0) {
			order = Float.compare(where1.z(), where2.z());
		}
		if (order != 0) {
			return order;
		}
		final Light a = light1.getLight();
		final Light b = light2.getLight();
		order = Float.compare(a.getColor().r(), b.getColor().r());
		if (order == 0) {
			order = Float.compare(a.getColor().g(), b.getColor().g());
		}
		if (order == 0) {
			order = Float.compare(a.getColor().b(), b.getColor().b());
		}
		if (order == 0) {
			order = Float.compare(a.getColor().a(), b.getColor().a());
		}
		if (order == 0) {
			order = Float.compare(a.getAttenuation().x(), b.getAttenuation().x());
		}
		if (order == 0) {
			order = Float.compare(a.getAttenuation().y(), b.getAttenuation().y());
		}
		if (order == 0) {
			order = Float.compare(a.getAttenuation().z(), b.getAttenuation().z());
		}
		return order;
	}

	private Light[] pick(final float minX, final float minY, final float minZ, final float maxX, final float maxY,
			final float maxZ) {
		final Light[] out = new Light[MAX_LIGHTS];
		int count = 0;
		for (final ComponentLightSun elem : this.componentSuns) {
			if (count >= MAX_LIGHTS) {
				LOGGER.error("more suns than light slots ({})", MAX_LIGHTS);
				return out;
			}
			out[count] = new Light(elem.getLight().getColor(), elem.getPosition(), elem.getLight().getAttenuation());
			out[count].setRadius(elem.getLight().getRadius());
			out[count].setRange(elem.getLight().getRange());
			count++;
		}
		final int free = MAX_LIGHTS - count;
		if (free <= 0 || this.componentLights.isEmpty()) {
			return out;
		}
		// The nearest local lights so far, nearest first, in arrays of this call (re-entrant, no boxing).
		final ComponentLight[] nearest = new ComponentLight[free];
		final Vector3f[] positions = new Vector3f[free];
		final float[] distances = new float[free];
		final float[] centres = new float[free];
		final float centreX = (minX + maxX) * 0.5f;
		final float centreY = (minY + maxY) * 0.5f;
		final float centreZ = (minZ + maxZ) * 0.5f;
		final float defaultDistance2 = this.lightRange * this.lightRange;
		final boolean anyOwnRange = !this.ownRanges.isEmpty();
		int kept = 0;
		for (final ComponentLight elem : this.componentLights) {
			final Vector3f where = elem.getPosition();
			if (where == null) {
				continue;
			}
			float maxDistance2 = defaultDistance2;
			final float lampRange = elem.getLight().getRange();
			if (lampRange > 0.0f) {
				maxDistance2 = lampRange * lampRange;
			} else if (anyOwnRange) {
				final Float own = this.ownRanges.get(elem);
				if (own != null) {
					maxDistance2 = own * own;
				}
			}
			final float dx = beside(where.x(), minX, maxX);
			final float dy = beside(where.y(), minY, maxY);
			final float dz = beside(where.z(), minZ, maxZ);
			final float distance2 = dx * dx + dy * dy + dz * dz;
			if (!(distance2 < maxDistance2)) {
				continue;
			}
			final float cx = where.x() - centreX;
			final float cy = where.y() - centreY;
			final float cz = where.z() - centreZ;
			final float centre2 = cx * cx + cy * cy + cz * cz;
			if (kept == free && compare(distance2, centre2, elem, where, distances[kept - 1], centres[kept - 1],
					nearest[kept - 1], positions[kept - 1]) >= 0) {
				continue;
			}
			// Insert before the lights that sort after it; drop the last one when full.
			int index = kept < free ? kept++ : free - 1;
			while (index > 0 && compare(distance2, centre2, elem, where, distances[index - 1], centres[index - 1],
					nearest[index - 1], positions[index - 1]) < 0) {
				distances[index] = distances[index - 1];
				centres[index] = centres[index - 1];
				positions[index] = positions[index - 1];
				nearest[index] = nearest[index - 1];
				index--;
			}
			distances[index] = distance2;
			centres[index] = centre2;
			positions[index] = where;
			nearest[index] = elem;
		}
		for (int iii = 0; iii < kept; iii++) {
			final Light src = nearest[iii].getLight();
			out[count] = new Light(src.getColor(), positions[iii], src.getAttenuation(), src.getDirection(), 0.0f,
					0.0f);
			// Pass cutoff cosines directly (already computed)
			out[count].setCutoffCos(src.getCutoffCos());
			out[count].setCutoffCosInner(src.getCutoffCosInner());
			out[count].setRadius(src.getRadius());
			// how far it reaches: the distance it was chosen with (the lamp's own range when it has one, else the engine's)
			out[count].setRange(getLightRange(nearest[iii]));
			count++;
		}
		return out;
	}
	
}
