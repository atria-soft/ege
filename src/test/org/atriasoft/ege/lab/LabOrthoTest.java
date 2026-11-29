package org.atriasoft.ege.lab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector3f;
import org.junit.jupiter.api.Test;

/** The three views along the axes of the four views: their axes, their zoom, their pan, their frame. */
class LabOrthoTest {

	private static final float EPSILON = 1.0e-3f;
	private static final float WIDTH = 472.0f;
	private static final float HEIGHT = 380.0f;

	/** The pixel (from the bottom left) where {@code point} is drawn, and its depth in front of the eye. */
	private static float[] pixelOf(final LabOrtho ortho, final Vector3f point) {
		final Vector3f eye = ortho.view().multiply(point);
		final Vector3f clip = ortho.projection(WIDTH, HEIGHT).multiply(eye);
		return new float[] { (clip.x() + 1.0f) * 0.5f * WIDTH, (clip.y() + 1.0f) * 0.5f * HEIGHT, -eye.z(), clip.z() };
	}

	/** In the view of {@code ortho} (x right, y up, z back), the direction of the world axis {@code axis}. */
	private static Vector3f seen(final LabOrtho ortho, final Vector3f axis) {
		final Matrix4f view = ortho.view();
		return view.multiply(axis).less(view.multiply(Vector3f.ZERO));
	}

	private static void assertNear(final Vector3f expected, final Vector3f actual) {
		assertEquals(expected.x(), actual.x(), EPSILON, "x of " + actual);
		assertEquals(expected.y(), actual.y(), EPSILON, "y of " + actual);
		assertEquals(expected.z(), actual.z(), EPSILON, "z of " + actual);
	}

	@Test
	void fromAboveXIsRightAndTheFrontIsDown() {
		final LabOrtho top = LabOrtho.top();
		assertNear(new Vector3f(1, 0, 0), seen(top, new Vector3f(1, 0, 0)));
		// +Z (the front) down the picture, +Y towards the eye.
		assertNear(new Vector3f(0, -1, 0), seen(top, new Vector3f(0, 0, 1)));
		assertNear(new Vector3f(0, 0, 1), seen(top, new Vector3f(0, 1, 0)));
		assertNear(new Vector3f(0, -1, 0), top.look());
	}

	@Test
	void fromTheFrontXIsRightAndYUp() {
		final LabOrtho front = LabOrtho.front();
		assertNear(new Vector3f(1, 0, 0), seen(front, new Vector3f(1, 0, 0)));
		assertNear(new Vector3f(0, 1, 0), seen(front, new Vector3f(0, 1, 0)));
		// The eye at +Z looks towards -Z.
		assertNear(new Vector3f(0, 0, 1), seen(front, new Vector3f(0, 0, 1)));
		assertNear(new Vector3f(0, 0, -1), front.look());
	}

	@Test
	void fromTheLeftTheFrontIsLeftAndYUp() {
		final LabOrtho left = LabOrtho.left();
		// A character faces +Z, his left side is +X: seen from his left, his front is on the left of the picture.
		assertNear(new Vector3f(-1, 0, 0), seen(left, new Vector3f(0, 0, 1)));
		assertNear(new Vector3f(0, 1, 0), seen(left, new Vector3f(0, 1, 0)));
		assertNear(new Vector3f(0, 0, 1), seen(left, new Vector3f(1, 0, 0)));
		assertNear(new Vector3f(-1, 0, 0), left.look());
	}

	@Test
	void theCentreIsInTheMiddleAndTheWholeGroundBetweenTheClipPlanes() {
		for (final LabOrtho ortho : new LabOrtho[] { LabOrtho.top(), LabOrtho.front(), LabOrtho.left() }) {
			final float[] middle = pixelOf(ortho, ortho.centre());
			assertEquals(WIDTH * 0.5f, middle[0], EPSILON);
			assertEquals(HEIGHT * 0.5f, middle[1], EPSILON);
			for (final float corner : new float[] { -LabRenderer.GROUND_HALF, LabRenderer.GROUND_HALF }) {
				final float[] far = pixelOf(ortho, new Vector3f(corner, 0.0f, corner));
				assertTrue(far[3] > -1.0f && far[3] < 1.0f, "depth " + far[3] + " of a corner of the ground");
			}
		}
	}

	@Test
	void theWheelZoomsAroundThePointUnderThePointer() {
		for (final LabOrtho ortho : new LabOrtho[] { LabOrtho.top(), LabOrtho.front(), LabOrtho.left() }) {
			final float x = 400.0f;
			final float y = 60.0f;
			final Vector3f under = ortho.pointAt(x, y, WIDTH, HEIGHT);
			final float before = ortho.metresPerPixel();
			ortho.zoom(3.0f, x, y, WIDTH, HEIGHT);
			assertTrue(ortho.metresPerPixel() < before, "closer");
			assertNear(under, ortho.pointAt(x, y, WIDTH, HEIGHT));
			final float[] pixel = pixelOf(ortho, under);
			assertEquals(x, pixel[0], 0.01f);
			assertEquals(y, pixel[1], 0.01f);
			ortho.zoom(-5.0f, x, y, WIDTH, HEIGHT);
			assertTrue(ortho.metresPerPixel() > before, "farther");
			assertNear(under, ortho.pointAt(x, y, WIDTH, HEIGHT));
		}
	}

	@Test
	void aDragMovesThePictureWithThePointer() {
		final LabOrtho front = LabOrtho.front();
		final Vector3f held = new Vector3f(0.3f, 1.2f, 0.0f);
		final float[] from = pixelOf(front, held);
		front.pan(25.0f, -10.0f);
		final float[] to = pixelOf(front, held);
		assertEquals(from[0] + 25.0f, to[0], 0.01f);
		assertEquals(from[1] - 10.0f, to[1], 0.01f);
	}

	@Test
	void aFramedBoxIsWholeAndFillsThePicture() {
		final float[] box = { -0.3f, 0.0f, -0.2f, 0.5f, 1.8f, 0.4f };
		for (final LabOrtho ortho : new LabOrtho[] { LabOrtho.top(), LabOrtho.front(), LabOrtho.left() }) {
			ortho.frame(box, WIDTH, HEIGHT);
			float widest = 0.0f;
			for (int i = 0; i < 8; i++) {
				final Vector3f corner = new Vector3f((i & 1) == 0 ? box[0] : box[3], (i & 2) == 0 ? box[1] : box[4],
						(i & 4) == 0 ? box[2] : box[5]);
				final float[] pixel = pixelOf(ortho, corner);
				assertTrue(pixel[0] >= 0.0f && pixel[0] <= WIDTH, "within the width: " + pixel[0]);
				assertTrue(pixel[1] >= 0.0f && pixel[1] <= HEIGHT, "within the height: " + pixel[1]);
				widest = Math.max(widest, Math.max(Math.abs(pixel[0] - WIDTH * 0.5f) / (WIDTH * 0.5f),
						Math.abs(pixel[1] - HEIGHT * 0.5f) / (HEIGHT * 0.5f)));
			}
			assertEquals(LabCamera.FRAME_FILL, widest, EPSILON);
		}
	}
}
