package org.atriasoft.ege.render;

import java.util.concurrent.atomic.AtomicLong;

import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.backend3d.OpenGL.Flag;

/**
 * The depth test of a draw through the facade: the fallbacks of ege's components and of the sky (what the render API could not
 * draw this frame: a lamp before its palette or its mesh is sent, a sky box without its native program) draw with whatever depth
 * test their caller left to the facade, and a view drawn through the render API leaves it off (the editors' 3D widget turns it
 * on for the draws of their {@code onDrawScene}, dementia does not touch the facade any more): a lamp would show through the
 * walls in the first frames after a load. Each fallback draw runs between {@link #on()} and {@link #close()}: the depth test is
 * on for the draw and the state the facade had comes back after it (nothing changes when the caller had turned it on already,
 * as the editors do). The flag is only recorded; the facade applies it with the draw's own {@code updateAllFlags}.
 * <p>
 * It counts the fallback draws made ({@link #draws()}), for the probe of the first frames of a scene
 * ({@code dementia/capture/CaptureRun}). Goes with the facade (lot R4.6).
 *
 * @deprecated the facade goes with lot R4.6
 */
@Deprecated
public final class FacadeDepth implements AutoCloseable {
	/** The fallback draws begun, every thread. */
	private static final AtomicLong DRAWS = new AtomicLong();
	/** The fallback draws that found the depth test off, and turned it on. */
	private static final AtomicLong TURNED_ON = new AtomicLong();
	/** The fallback draws that began with the depth test off in the facade after {@link #on()} turned it on: none, or the probe fails. */
	private static final AtomicLong UNTESTED = new AtomicLong();
	/** What a facade that cannot run gets: no draw goes through it, nothing is set. */
	private static final FacadeDepth NOTHING = new FacadeDepth(false);

	/** Whether the depth test was off when the draw began: {@link #close()} turns it off again. */
	private final boolean turnedOn;

	private FacadeDepth(final boolean turnedOn) {
		this.turnedOn = turnedOn;
	}

	/**
	 * Begin a draw through the facade: the depth test is on until {@link #close()}.
	 * @return the draw to close, in a try-with-resources around the draw
	 */
	public static FacadeDepth on() {
		if (!SceneView.facadeUsable()) {
			return FacadeDepth.NOTHING;
		}
		FacadeDepth.DRAWS.incrementAndGet();
		final boolean wasOn = OpenGL.isEnabled(Flag.flag_depthTest);
		if (!wasOn) {
			FacadeDepth.TURNED_ON.incrementAndGet();
			OpenGL.enable(Flag.flag_depthTest);
		}
		if (!OpenGL.isEnabled(Flag.flag_depthTest)) {
			FacadeDepth.UNTESTED.incrementAndGet();
		}
		return wasOn ? FacadeDepth.NOTHING : new FacadeDepth(true);
	}

	/** Give the facade the depth test it had before {@link #on()}. */
	@Override
	public void close() {
		if (this.turnedOn) {
			OpenGL.disable(Flag.flag_depthTest);
		}
	}

	/** @return the draws through the facade made by the fallbacks of ege since the start, each of them with the depth test on */
	public static long draws() {
		return FacadeDepth.DRAWS.get();
	}

	/** @return the fallback draws that the facade would have drawn without the depth test (a flag that did not stick): 0 */
	public static long untested() {
		return FacadeDepth.UNTESTED.get();
	}

	/**
	 * @return how many of these draws found the depth test off (the ones that would have shown through the walls without
	 *         {@link #on()}); the editors' 3D widget leaves it on, so they count none
	 */
	public static long turnedOn() {
		return FacadeDepth.TURNED_ON.get();
	}
}
