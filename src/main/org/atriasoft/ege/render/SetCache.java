package org.atriasoft.ege.render;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

import org.atriasoft.gale.render.GpuObject;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.SetLayout;

/**
 * One {@link ResourceSet} of a drawer, made again when what it binds changed. A set that samples a texture belongs to
 * that texture: a {@link org.atriasoft.gale.render.RenderTarget} that makes its textures again (a resize) leaves the set
 * pointing at destroyed ones, so the set is made again whenever its <b>key</b> differs from the one it was made with: the
 * textures it binds (compared by identity, a destroyed one counts as changed) and, for a target, its generation
 * ({@link TargetPool#generation}). Lesson 3 of pilot 3 of R4 (gale/doc/RENDER_API.md section 8), made once for all of ege's
 * drawers. The old set goes through {@code destroyLater}. Rendering thread only.
 */
public final class SetCache {
	private ResourceSet set;
	private List<?> key;
	private RenderDevice device;
	private int builds;

	/**
	 * The set for a key: the one made before when the key is the same, a new one otherwise.
	 * @param current the device of the frame
	 * @param layout the layout of the set
	 * @param newKey what the set binds: textures (identity) and generations (value), in a fixed order
	 * @param bindings makes the bindings, called only when the set is made
	 * @return the set
	 */
	public ResourceSet get(final RenderDevice current, final SetLayout layout, final List<?> newKey, final Supplier<List<ResourceBinding>> bindings) {
		if (this.set != null && this.device == current && !this.set.isDestroyed() && sameKey(newKey)) {
			return this.set;
		}
		release();
		this.set = current.createResourceSet(layout, bindings.get());
		this.key = List.copyOf(newKey);
		this.device = current;
		this.builds++;
		return this.set;
	}

	private boolean sameKey(final List<?> newKey) {
		if (this.key == null || this.key.size() != newKey.size()) {
			return false;
		}
		for (int i = 0; i < newKey.size(); i++) {
			final Object before = this.key.get(i);
			final Object now = newKey.get(i);
			if (now instanceof final GpuObject object) {
				// a texture is the same only when it is the same object and still alive
				if (before != now || object.isDestroyed()) {
					return false;
				}
			} else if (!Objects.equals(before, now)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * How many times the set was made.
	 * @return the count
	 */
	public int builds() {
		return this.builds;
	}

	/**
	 * The set as it is now.
	 * @return the set, null before the first {@link #get}
	 */
	public ResourceSet current() {
		return this.set;
	}

	/** Give the set back ({@code destroyLater}); the next {@link #get} makes another. */
	public void release() {
		if (this.set != null && this.device != null && !this.set.isDestroyed()) {
			this.device.destroyLater(this.set);
		}
		this.set = null;
		this.key = null;
		this.device = null;
	}
}
