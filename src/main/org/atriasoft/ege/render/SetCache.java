package org.atriasoft.ege.render;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

import org.atriasoft.gale.render.GpuObject;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.SetLayout;

/**
 * The {@link ResourceSet}s of a drawer, one per <b>key</b>: what a set binds is its key, the textures it samples (compared by
 * identity, a destroyed one counts as changed) and, for a target, its generation ({@link TargetPool#generation}). A set that
 * samples a texture belongs to that texture: a {@link org.atriasoft.gale.render.RenderTarget} that makes its textures again (a
 * resize) leaves the set pointing at destroyed ones, so a set is made again whenever no live one has the key asked for. Lesson 3
 * of pilot 3 of R4 (gale/doc/RENDER_API.md section 8), made once for all of ege's drawers.
 * <p>
 * It keeps up to {@link #CAPACITY} sets, the most recently used: a view that alternates between a few keys (the insets of a
 * game swap the shadow maps of its receivers from one view to the next) finds the set of each of them instead of making one at
 * every draw. A set that falls out of the cache, or that a destroyed texture made useless, goes through {@code destroyLater}.
 * Rendering thread only.
 */
public final class SetCache {
	/** How many sets are kept: a view and a few insets, never one per frame. */
	public static final int CAPACITY = 4;

	/** A set, what it was made with and when it was last asked for. */
	private static final class Entry {
		final ResourceSet set;
		final List<?> key;
		final RenderDevice device;
		long used;

		Entry(final ResourceSet set, final List<?> key, final RenderDevice device) {
			this.set = set;
			this.key = key;
			this.device = device;
		}
	}

	private final List<Entry> entries = new ArrayList<>(SetCache.CAPACITY);
	private Entry latest;
	private long clock;
	private int builds;

	/**
	 * The set for a key: the one made before when a live one has the key, a new one otherwise.
	 * @param current the device of the frame
	 * @param layout the layout of the set
	 * @param newKey what the set binds: textures (identity) and generations (value), in a fixed order
	 * @param bindings makes the bindings, called only when the set is made
	 * @return the set
	 */
	public ResourceSet get(final RenderDevice current, final SetLayout layout, final List<?> newKey, final Supplier<List<ResourceBinding>> bindings) {
		final ResourceSet found = find(current, newKey);
		return found != null ? found : put(current, layout, newKey, bindings.get());
	}

	/**
	 * The live set that has this key (nothing is allocated: for the draws that find it).
	 * @param current the device of the frame
	 * @param newKey the key
	 * @return the set, null when none has it
	 */
	public ResourceSet find(final RenderDevice current, final List<?> newKey) {
		for (int i = 0; i < this.entries.size(); i++) {
			final Entry entry = this.entries.get(i);
			if (entry.device == current && !entry.set.isDestroyed() && sameKey(entry.key, newKey)) {
				entry.used = ++this.clock;
				this.latest = entry;
				return entry.set;
			}
		}
		return null;
	}

	/**
	 * Make the set of a key nobody has: the least recently used one leaves when the cache is full.
	 * @param current the device of the frame
	 * @param layout the layout of the set
	 * @param newKey what the set binds (copied)
	 * @param bindings the bindings
	 * @return the new set
	 */
	public ResourceSet put(final RenderDevice current, final SetLayout layout, final List<?> newKey, final List<ResourceBinding> bindings) {
		prune();
		if (this.entries.size() >= SetCache.CAPACITY) {
			Entry oldest = this.entries.get(0);
			for (final Entry entry : this.entries) {
				if (entry.used < oldest.used) {
					oldest = entry;
				}
			}
			drop(oldest);
		}
		final Entry made = new Entry(current.createResourceSet(layout, bindings), List.copyOf(newKey), current);
		made.used = ++this.clock;
		this.entries.add(made);
		this.latest = made;
		this.builds++;
		return made.set;
	}

	/** Forget the sets that can never be asked for again: a destroyed set, or one that samples a destroyed texture. */
	private void prune() {
		for (int i = this.entries.size() - 1; i >= 0; i--) {
			final Entry entry = this.entries.get(i);
			if (entry.set.isDestroyed() || hasDestroyed(entry.key)) {
				drop(entry);
			}
		}
	}

	private static boolean hasDestroyed(final List<?> key) {
		for (int i = 0; i < key.size(); i++) {
			if (key.get(i) instanceof final GpuObject object && object.isDestroyed()) {
				return true;
			}
		}
		return false;
	}

	private void drop(final Entry entry) {
		this.entries.remove(entry);
		if (this.latest == entry) {
			this.latest = null;
		}
		if (!entry.set.isDestroyed()) {
			entry.device.destroyLater(entry.set);
		}
	}

	private static boolean sameKey(final List<?> before, final List<?> now) {
		if (before.size() != now.size()) {
			return false;
		}
		for (int i = 0; i < now.size(); i++) {
			final Object was = before.get(i);
			final Object is = now.get(i);
			if (is instanceof final GpuObject object) {
				// a texture is the same only when it is the same object and still alive
				if (was != is || object.isDestroyed()) {
					return false;
				}
			} else if (!Objects.equals(was, is)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * How many times a set was made.
	 * @return the count
	 */
	public int builds() {
		return this.builds;
	}

	/**
	 * How many sets are kept now.
	 * @return the count, at most {@link #CAPACITY}
	 */
	public int size() {
		return this.entries.size();
	}

	/**
	 * The set last asked for or made.
	 * @return the set, null before the first {@link #get}
	 */
	public ResourceSet current() {
		return this.latest == null ? null : this.latest.set;
	}

	/** Give every set back ({@code destroyLater}); the next {@link #get} makes another. */
	public void release() {
		for (final Entry entry : List.copyOf(this.entries)) {
			drop(entry);
		}
		this.latest = null;
	}
}
