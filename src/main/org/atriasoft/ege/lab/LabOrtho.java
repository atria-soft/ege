package org.atriasoft.ege.lab;

import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector3f;

/**
 * The camera of a view with no perspective along an axis of the world ({@link LabView#setFourViews}): from above
 * ({@link #top}: X to the right, Z (the front) down the picture), from the front ({@link #front}: the eye at +Z, X
 * to the right, Y up) or from the left ({@link #left}: the eye at +X, the front to the left, Y up). It looks at
 * {@link #centre()}, which is in the middle of the picture, and shows {@link #metresPerPixel()} metres in a pixel;
 * the wheel zooms around the point under the pointer, a drag pans. Pixels from the bottom left corner of the
 * view, y up.
 */
final class LabOrtho {

	/** How far the eye stays back from the centre, metres: the whole ground (2 km round) in front of it. */
	static final float EYE_DISTANCE = 4000.0f;
	static final float NEAR = 1.0f;
	static final float FAR = 2.0f * EYE_DISTANCE;
	/** The metres in a pixel at the start, and the least and most. */
	static final float START_METRES_PER_PIXEL = 0.02f;
	static final float MIN_METRES_PER_PIXEL = 1.0e-4f;
	static final float MAX_METRES_PER_PIXEL = 50.0f;

	/** The axes of the picture in the world: to the right, up, and back towards the eye (right x up). */
	private final Vector3f right;
	private final Vector3f up;
	private final Vector3f back;
	private Vector3f centre = Vector3f.ZERO;
	private float metresPerPixel = START_METRES_PER_PIXEL;

	private LabOrtho(final Vector3f right, final Vector3f up) {
		this.right = right;
		this.up = up;
		this.back = right.cross(up);
	}

	/** The view from above: X to the right, -Z (the back) up the picture, the eye at +Y. */
	static LabOrtho top() {
		return new LabOrtho(new Vector3f(1.0f, 0.0f, 0.0f), new Vector3f(0.0f, 0.0f, -1.0f));
	}

	/** The view from the front: the eye at +Z looking towards -Z, X to the right, Y up. */
	static LabOrtho front() {
		return new LabOrtho(new Vector3f(1.0f, 0.0f, 0.0f), new Vector3f(0.0f, 1.0f, 0.0f));
	}

	/** The view from the left side: the eye at +X looking towards -X, -Z to the right (the front left), Y up. */
	static LabOrtho left() {
		return new LabOrtho(new Vector3f(0.0f, 0.0f, -1.0f), new Vector3f(0.0f, 1.0f, 0.0f));
	}

	/** The point in the middle of the picture. */
	Vector3f centre() {
		return this.centre;
	}

	/** The metres a pixel shows. */
	float metresPerPixel() {
		return this.metresPerPixel;
	}

	/** The direction the eye looks in (towards the scene). */
	Vector3f look() {
		return this.back.multiply(-1.0f);
	}

	/** Where the eye is: far back from the centre, so the whole scene is in front of it. */
	Vector3f eye() {
		return this.centre.add(this.back.multiply(EYE_DISTANCE));
	}

	/** The world to the eye: x to the right, y up, the scene at negative z (as {@link LabCamera#view}). */
	Matrix4f view() {
		final Vector3f eye = eye();
		final Vector3f r = this.right;
		final Vector3f u = this.up;
		final Vector3f f = this.back;
		return new Matrix4f(r.x(), r.y(), r.z(), -r.dot(eye), u.x(), u.y(), u.z(), -u.dot(eye), f.x(), f.y(), f.z(),
				-f.dot(eye), 0.0f, 0.0f, 0.0f, 1.0f);
	}

	/** The projection of a picture of {@code width} by {@code height} pixels. */
	Matrix4f projection(final float width, final float height) {
		final float halfX = 0.5f * width * this.metresPerPixel;
		final float halfY = 0.5f * height * this.metresPerPixel;
		return Matrix4f.createMatrixOrtho(-halfX, halfX, -halfY, halfY, NEAR, FAR);
	}

	/**
	 * The point of the world under the pixel {@code (x, y)} of a picture of {@code width} by {@code height}, at the
	 * depth of the centre.
	 */
	Vector3f pointAt(final float x, final float y, final float width, final float height) {
		return this.centre.add(this.right.multiply((x - 0.5f * width) * this.metresPerPixel))
				.add(this.up.multiply((y - 0.5f * height) * this.metresPerPixel));
	}

	/**
	 * Zoom by {@code steps} notches of the wheel (positive: closer) around the pixel {@code (x, y)} of a picture of
	 * {@code width} by {@code height}: the point under it stays under it.
	 */
	void zoom(final float steps, final float x, final float y, final float width, final float height) {
		final Vector3f held = pointAt(x, y, width, height);
		this.metresPerPixel = clamp(this.metresPerPixel * (float) Math.pow(LabCamera.ZOOM_STEP, -steps));
		final Vector3f now = pointAt(x, y, width, height);
		this.centre = this.centre.add(held.less(now));
	}

	/** The pointer dragged {@code (dx, dy)} pixels: the picture follows it. */
	void pan(final float dx, final float dy) {
		this.centre = this.centre.less(this.right.multiply(dx * this.metresPerPixel))
				.less(this.up.multiply(dy * this.metresPerPixel));
	}

	/**
	 * Show the whole of {@code box} ({@code {minX, minY, minZ, maxX, maxY, maxZ}}, metres) in the middle of a
	 * picture of {@code width} by {@code height} pixels, filling {@link LabCamera#FRAME_FILL} of it.
	 */
	void frame(final float[] box, final float width, final float height) {
		this.centre = new Vector3f((box[0] + box[3]) * 0.5f, (box[1] + box[4]) * 0.5f, (box[2] + box[5]) * 0.5f);
		final Vector3f extent = new Vector3f(box[3] - box[0], box[4] - box[1], box[5] - box[2]);
		final float across = Math.abs(this.right.dot(extent));
		final float high = Math.abs(this.up.dot(extent));
		if (!(width > 0.0f) || !(height > 0.0f)) {
			return;
		}
		final float fit = Math.max(across / width, high / height) / LabCamera.FRAME_FILL;
		this.metresPerPixel = clamp(fit > 0.0f ? fit : START_METRES_PER_PIXEL);
	}

	private static float clamp(final float value) {
		return Math.max(MIN_METRES_PER_PIXEL, Math.min(MAX_METRES_PER_PIXEL, value));
	}
}
