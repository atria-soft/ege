package org.atriasoft.ege.scenecheck;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import javax.imageio.ImageIO;

import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.render.SceneView;
import org.atriasoft.ege.render.ShapeRenderer;
import org.atriasoft.ege.render.ViewPass;
import org.atriasoft.ege.render.ViewShapes;
import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.TextureFormat;

/**
 * The check of {@link ViewShapes} on a real device (lot R4.6b of gale/doc/RENDER_R4_EDITORS.md): a gale application without ewol that
 * draws each case of {@link ViewShapesCheckCases} over a terrain the render API draws (the editors' terrain: a {@link ShapeRenderer},
 * depth in [0, 1]) the way {@code Ege3DSceneWidget.onDraw} does, through {@link ViewShapes} in the scope of the view. Two variants of
 * each case: <i>base</i> (the terrain alone) and <i>full</i> (terrain and shapes); each is drawn twice and the two pictures must be
 * equal (the draw is deterministic), and the shapes must change at least one pixel of the base (a case that draws nothing is a
 * failure). Pictures and the number of pixels each case draws go to the output folder and to the log.
 */
final class ViewShapesCheckApplication extends GaleApplication {
	private static final int WIDTH = 640;
	private static final int HEIGHT = 360;
	private static final float FOV = 3.14f * 0.5f;
	private static final Color BACKGROUND = new Color(0.45f, 0.55f, 0.7f, 1.0f);
	/** The cases that may draw nothing: a mesh in the very plane of the terrain, which the depth test (LESS) leaves behind it where the depths tie. */
	private static final Set<String> MAY_DRAW_NOTHING = Set.of("triangles_coplanar");

	/** A way to draw a case. */
	private enum Variant {
		BASE, FULL
	}

	/** One picture to take: a case and a variant. */
	private record Job(String name, Variant variant) {
		String key() {
			return this.name + "." + this.variant.name().toLowerCase();
		}
	}

	/** How two pictures differ. */
	private record Diff(int pixels, int levels, int x0, int y0, int x1, int y1) {
		String describe() {
			return this.pixels == 0 ? "0px" : this.pixels + "px/" + this.levels + "levels/bbox=" + this.x0 + "," + this.y0 + "," + this.x1 + "," + this.y1;
		}
	}

	private final Path output;
	private final Map<String, Consumer<ViewShapes>> cases = ViewShapesCheckCases.cases();
	private final List<Job> jobs = new ArrayList<>();
	private final Map<String, PixelData> pictures = new ConcurrentHashMap<>();
	private final ShapeRenderer terrain = new ShapeRenderer();
	private final ShapeRenderer shapes = new ShapeRenderer();
	private final Camera camera = new Camera();
	private final Matrix4f projection = Matrix4f.createMatrixPerspective(ViewShapesCheckApplication.FOV,
			(float) ViewShapesCheckApplication.WIDTH / ViewShapesCheckApplication.HEIGHT, 0.1f, 500.0f);
	private boolean ready;
	private int job;
	private int frameOfJob;
	private RuntimeException failure;
	private boolean vulkan;
	private Boolean passed;

	ViewShapesCheckApplication(final Path output) {
		this.output = output;
		setSize(new Vector2f(ViewShapesCheckApplication.WIDTH, ViewShapesCheckApplication.HEIGHT));
		this.camera.setPitch((float) Math.PI * 0.3f);
		this.camera.setPosition(new Vector3f(0, 10, 12));
	}

	@Override
	public void onCreate(final GaleContext context) {
		this.ready = true;
	}

	@Override
	public void onDraw(final GaleContext context) {
		if (!this.ready) {
			return;
		}
		try {
			final Frame frame = context.getFrame();
			if (frame == null) {
				throw new IllegalStateException("onDraw without a frame of the device");
			}
			if (this.jobs.isEmpty()) {
				final RenderDevice device = context.getRenderDevice();
				this.vulkan = "vulkan".equals(device.capabilities().backend());
				System.out.println("view-shapes-check-run: " + (this.vulkan ? "VK_DEVICE=" : "GL_RENDERER=") + device.capabilities().deviceName());
				System.out.flush();
				for (final String name : this.cases.keySet()) {
					for (final Variant variant : Variant.values()) {
						this.jobs.add(new Job(name, variant));
					}
				}
			}
			final Job current = this.jobs.get(this.job);
			drawJob(current);
			final String key = current.key() + "." + this.frameOfJob;
			frame.captureWindow(pixels -> this.pictures.put(key, pixels));
			this.frameOfJob++;
			if (this.frameOfJob == 2) {
				this.frameOfJob = 0;
				this.job++;
			}
		} catch (final RuntimeException ex) {
			this.failure = ex;
			throw ex;
		}
		if (this.job >= this.jobs.size()) {
			context.stop();
		} else {
			markDrawingIsNeeded();
		}
	}

	/** One frame, as {@code Ege3DSceneWidget.onDraw} draws one: the terrain by the API, then the shapes of the view over it. */
	private void drawJob(final Job current) {
		final PixelRect rect = new PixelRect(0, 0, ViewShapesCheckApplication.WIDTH, ViewShapesCheckApplication.HEIGHT);
		final SceneView view = new SceneView("default", this.camera, this.projection, rect);
		try (ViewPass pass = ViewPass.open(rect, ViewShapesCheckApplication.BACKGROUND)) {
			this.terrain.begin(pass, this.projection, this.camera.getConvertionMatrix());
			this.terrain.triangles(ViewShapesCheckCases.terrain(false), ViewShapesCheckCases.terrainColor(false), Matrix4f.IDENTITY, true, true);
			this.terrain.triangles(ViewShapesCheckCases.terrain(true), ViewShapesCheckCases.terrainColor(true), Matrix4f.IDENTITY, true, true);
			this.terrain.end();
			if (current.variant() == Variant.FULL) {
				try (ViewShapes.Scope scope = ViewShapes.open(this.shapes, pass, view)) {
					this.cases.get(current.name()).accept(ViewShapes.create());
				}
			}
		}
	}

	boolean vulkan() {
		return this.vulkan;
	}

	Boolean passed() {
		return this.passed;
	}

	@Override
	public void onDestroy(final GaleContext context) {
		boolean ok = this.failure == null;
		if (this.failure != null) {
			System.out.println("FAIL a frame failed: " + this.failure);
		}
		this.terrain.release();
		this.shapes.release();
		try {
			Files.createDirectories(this.output);
			ok &= report();
		} catch (final IOException | RuntimeException ex) {
			ex.printStackTrace(System.out);
			ok = false;
		}
		this.passed = ok;
		if (!SceneCheckRun.HEADLESS) {
			ViewShapesCheckRun.verdict(ok);
		}
	}

	private PixelData picture(final Job current, final int frame) {
		return this.pictures.get(current.key() + "." + frame);
	}

	private boolean report() throws IOException {
		boolean ok = true;
		if (this.jobs.isEmpty() || this.job < this.jobs.size()) {
			System.out.println("FAIL the check ended before its last picture");
			return false;
		}
		for (final Job current : this.jobs) {
			for (int frame = 0; frame < 2; frame++) {
				final PixelData pixels = picture(current, frame);
				if (pixels == null) {
					System.out.println("FAIL no picture for " + current.key() + " frame " + frame);
					return false;
				}
				if (pixels.format() != TextureFormat.RGBA8 || pixels.width() != ViewShapesCheckApplication.WIDTH
						|| pixels.height() != ViewShapesCheckApplication.HEIGHT) {
					System.out.println("FAIL the capture of " + current.key() + " is " + pixels.width() + "x" + pixels.height() + " " + pixels.format());
					return false;
				}
			}
			// the same variant drawn twice is the same picture
			final Diff again = compare(picture(current, 0), picture(current, 1));
			if (again.pixels() != 0) {
				System.out.println("FAIL " + current.key() + " is not stable: its two frames differ by " + again.describe());
				ok = false;
			}
			if (current.variant() == Variant.FULL) {
				write(picture(current, 1), current.name() + ".png");
			}
		}
		for (final String name : this.cases.keySet()) {
			final Diff drawn = compare(picture(new Job(name, Variant.BASE), 1), picture(new Job(name, Variant.FULL), 1));
			System.out.println("view-shapes-check: CASE " + name + " drawn=" + drawn.describe());
			if (drawn.pixels() == 0 && !ViewShapesCheckApplication.MAY_DRAW_NOTHING.contains(name)) {
				System.out.println("FAIL " + name + " draws nothing over the terrain");
				ok = false;
			}
		}
		System.out.flush();
		return ok;
	}

	private static Diff compare(final PixelData one, final PixelData other) {
		int pixels = 0;
		int levels = 0;
		int x0 = Integer.MAX_VALUE;
		int y0 = Integer.MAX_VALUE;
		int x1 = -1;
		int y1 = -1;
		for (int y = 0; y < one.height(); y++) {
			for (int x = 0; x < one.width(); x++) {
				final int offset = (y * one.width() + x) * 4;
				int largest = 0;
				for (int channel = 0; channel < 4; channel++) {
					largest = Math.max(largest, Math.abs((one.data()[offset + channel] & 0xff) - (other.data()[offset + channel] & 0xff)));
				}
				if (largest != 0) {
					pixels++;
					levels = Math.max(levels, largest);
					x0 = Math.min(x0, x);
					y0 = Math.min(y0, y);
					x1 = Math.max(x1, x);
					y1 = Math.max(y1, y);
				}
			}
		}
		return new Diff(pixels, levels, x0, y0, x1, y1);
	}

	private void write(final PixelData pixels, final String file) throws IOException {
		final BufferedImage image = new BufferedImage(pixels.width(), pixels.height(), BufferedImage.TYPE_INT_RGB);
		for (int y = 0; y < pixels.height(); y++) {
			for (int x = 0; x < pixels.width(); x++) {
				final int at = (y * pixels.width() + x) * 4;
				image.setRGB(x, y, (pixels.data()[at] & 0xff) << 16 | (pixels.data()[at + 1] & 0xff) << 8 | pixels.data()[at + 2] & 0xff);
			}
		}
		ImageIO.write(image, "png", this.output.resolve(file).toFile());
	}
}
