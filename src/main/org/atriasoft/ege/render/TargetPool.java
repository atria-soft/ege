package org.atriasoft.ege.render;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderTarget;
import org.atriasoft.gale.render.RenderTargetDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The targets of a {@link ScenePasses}: one {@link RenderTarget} per {@link TargetSpec} written (per view name for the
 * targets of the size of the view), made at the first {@link #ensure}, resized by it ({@code destroyLater} of the old
 * textures: a frame in flight may still sample them), made again on another device, and given back by {@link #release()} or
 * when a view has been absent for {@link #ABSENT_FRAMES} frames (see {@link #dropAbsent}). Each target has a <b>generation</b> that changes whenever
 * its textures were made again, so that the sets that sample it ({@link SetCache}) are made again too (lesson 3 of pilot 3 of R4,
 * gale/doc/RENDER_API.md section 8). Rendering thread only.
 */
public final class TargetPool {
	private static final Logger LOGGER = LoggerFactory.getLogger(TargetPool.class);
	/** A view absent for this many frames in a row gives its targets back. */
	public static final int ABSENT_FRAMES = 16;

	private static final class Entry {
		final TargetSpec spec;
		final String view;
		RenderTarget target;
		long generation;
		long lastSeen;

		Entry(final TargetSpec spec, final String view) {
			this.spec = spec;
			this.view = view;
		}
	}

	/**
	 * What an entry is held under: the name, and the view for a target of the size of the view (null for a fixed one). A record,
	 * not a joined string: a fixed target named {@code a@v} and the target {@code a} of the view {@code v} are two keys.
	 */
	private record Key(String name, String view) {
		String label() {
			return this.view == null ? this.name : this.name + "@" + this.view;
		}
	}

	private final Map<Key, Entry> entries = new HashMap<>();
	/** The size (width, height) of the last attempt that failed, by target: a size the device refuses is said once. */
	private final Map<Key, List<Integer>> failures = new HashMap<>();
	private RenderDevice device;
	/** Counts the (re)makes of any target: never repeats, even for a target made again from nothing. */
	private long makes;

	private static Key key(final TargetSpec spec, final String view) {
		return new Key(spec.name(), spec.size() instanceof TargetSize.OfView ? view : null);
	}

	/**
	 * Make the target of {@code spec} for the view, or resize it. A size of nothing (a view of no pixel) changes nothing: the
	 * target stays as it is, or is not made.
	 * @param device the device of the frame
	 * @param frameIndex the index of the frame being drawn (the view is seen in it)
	 * @param spec the target
	 * @param view the name of the view
	 * @param width the width of the view in pixels (read for the targets of the size of the view only)
	 * @param height the height of the view in pixels
	 */
	public void ensure(final RenderDevice device, final long frameIndex, final TargetSpec spec, final String view, final int width, final int height) {
		if (this.device != device) {
			release();
			this.device = device;
		}
		final int w = spec.size() instanceof final TargetSize.Fixed fixed ? fixed.width() : width;
		final int h = spec.size() instanceof final TargetSize.Fixed fixed ? fixed.height() : height;
		final Key key = TargetPool.key(spec, view);
		Entry entry = this.entries.get(key);
		if (entry == null) {
			if (w <= 0 || h <= 0) {
				return;
			}
			entry = new Entry(spec, view);
			this.entries.put(key, entry);
		}
		entry.lastSeen = frameIndex;
		try {
			if (entry.target == null) {
				entry.target = RenderTarget.create(device, TargetPool.desc(device, spec, key.label(), w, h));
				entry.generation = ++this.makes;
			} else if (entry.target.ensureSize(w, h)) {
				entry.generation = ++this.makes;
			}
			this.failures.remove(key);
		} catch (final RuntimeException e) {
			// a size or a format the device refuses: said once per size, the target does not exist (a reader finds none)
			if (!List.of(w, h).equals(this.failures.put(key, List.of(w, h)))) {
				LOGGER.error("The target {} ({}x{}) cannot be made on this device", key.label(), w, h, e);
			}
			if (entry.target != null) {
				// a target whose resize failed has lost its textures: give back what is left of it
				try {
					entry.target.destroy();
				} catch (final RuntimeException again) {
					LOGGER.debug("The target {} that could not be resized was not given back", key.label(), again);
				}
			}
			this.entries.remove(key);
		}
	}

	/**
	 * The description of a target: a depth format is a depth-only target; a colour format a colour target with the best depth
	 * the device has ({@code DEPTH24}, else {@code DEPTH32F}, as the scene target of dementia).
	 */
	static RenderTargetDesc desc(final RenderDevice device, final TargetSpec spec, final String label, final int width, final int height) {
		if (spec.format().isDepth()) {
			return new RenderTargetDesc(label, width, height, List.of(), TargetPool.supported(device, spec.format()), spec.samples());
		}
		return new RenderTargetDesc(label, width, height, List.of(spec.format()), TargetPool.bestDepth(device), spec.samples());
	}

	private static TextureFormat supported(final RenderDevice device, final TextureFormat wanted) {
		if (device.capabilities().depthFormats().contains(wanted) || device.capabilities().depthFormats().isEmpty()) {
			return wanted;
		}
		return TargetPool.bestDepth(device);
	}

	private static TextureFormat bestDepth(final RenderDevice device) {
		final Set<TextureFormat> formats = device.capabilities().depthFormats();
		if (formats.contains(TextureFormat.DEPTH24)) {
			return TextureFormat.DEPTH24;
		}
		return formats.contains(TextureFormat.DEPTH32F) ? TextureFormat.DEPTH32F : null;
	}

	/**
	 * The target of a name for a view.
	 * @param name the name of a {@link TargetSpec}
	 * @param view the name of the view (ignored by a target of fixed size)
	 * @return the target, null when it was not made
	 */
	public RenderTarget target(final String name, final String view) {
		final Entry entry = this.entries.get(new Key(name, view));
		if (entry != null) {
			return entry.target;
		}
		final Entry fixed = this.entries.get(new Key(name, null));
		return fixed == null ? null : fixed.target;
	}

	/**
	 * The generation of a target: changes when its textures were made again.
	 * @param name the name of a {@link TargetSpec}
	 * @param view the name of the view
	 * @return the generation, 0 when there is no such target
	 */
	public long generation(final String name, final String view) {
		Entry entry = this.entries.get(new Key(name, view));
		if (entry == null) {
			entry = this.entries.get(new Key(name, null));
		}
		return entry == null || entry.target == null ? 0 : entry.generation;
	}

	/**
	 * How many targets are held.
	 * @return the count
	 */
	public int size() {
		return this.entries.size();
	}

	/**
	 * Give back the targets of the views that went {@link #ABSENT_FRAMES} frames or more without being seen (the fixed ones stay):
	 * a view last seen at frame n keeps its targets through frame n + {@link #ABSENT_FRAMES} (16 frames absent), and gives them back
	 * when frame n + 17 asks, which is also the frame it comes back in, before it makes them again.
	 * @param frameIndex the index of the frame being drawn
	 */
	public void dropAbsent(final long frameIndex) {
		final Iterator<Entry> it = this.entries.values().iterator();
		while (it.hasNext()) {
			final Entry entry = it.next();
			if (entry.spec.size() instanceof TargetSize.OfView && frameIndex - entry.lastSeen > TargetPool.ABSENT_FRAMES) {
				if (entry.target != null) {
					entry.target.destroy();
				}
				it.remove();
			}
		}
	}

	/**
	 * Give back the target of a name, for every view (a pass that is gone: the shadow maps of a released engine).
	 * @param name the name of a {@link TargetSpec}
	 */
	public void drop(final String name) {
		final Iterator<Entry> it = this.entries.values().iterator();
		while (it.hasNext()) {
			final Entry entry = it.next();
			if (entry.spec.name().equals(name)) {
				if (entry.target != null) {
					entry.target.destroy();
				}
				it.remove();
			}
		}
		this.failures.keySet().removeIf(key -> key.name().equals(name));
	}

	/** Give every target back ({@code destroyLater}, once the frames in flight are over). */
	public void release() {
		for (final Entry entry : this.entries.values()) {
			if (entry.target != null) {
				try {
					entry.target.destroy();
				} catch (final RuntimeException e) {
					LOGGER.debug("A target of a device that is gone was not given back", e);
				}
			}
		}
		this.entries.clear();
		this.failures.clear();
		this.device = null;
	}
}
