package org.atriasoft.ege.scenecheck;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
import org.atriasoft.gale.backend3d.FacadeMode;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.backend3d.OpenGL.Flag;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.resource.ResourceColored3DObject;

/**
 * The equivalence check of {@link ViewShapes} against gale's {@code ResourceColored3DObject} (lot R4.6b of
 * gale/doc/RENDER_R4_EDITORS.md): a gale application without ewol that draws each case of {@link ViewShapesCheckCases} over a terrain
 * the render API draws (the editors' terrain: a {@link ShapeRenderer}, depth in [0, 1]) the way {@code Ege3DSceneWidget.onDraw}
 * does, once with the shapes through the facade (OpenGL only) and once through {@link ViewShapes} in the scope of the view, and
 * measures the pixels apart. Three variants of each case: <i>full</i> (terrain and shapes), <i>only</i> (the shapes alone over the
 * background: what differs there is coverage, colour or blend, never the depth range) and <i>lifted</i> (the shapes moved an epsilon
 * nearer the camera: the ablation of the depth ties, which leaves nothing to differ in the contact class). Each variant is drawn twice
 * and the two pictures must be equal (the draw is deterministic). On Vulkan only {@code ViewShapes} is drawn (the facade cannot run).
 * Pictures and measures go to the output folder.
 */
final class ViewShapesCheckApplication extends GaleApplication {
	private static final int WIDTH = 640;
	private static final int HEIGHT = 360;
	private static final float FOV = 3.14f * 0.5f;
	/** What the lifted variant moves the shapes by: 0.01 toward the camera, a hundred times the rounding of the depth at 15 units. */
	private static final Vector3f LIFT = new Vector3f(0.0f, 0.0064f, 0.0077f);
	/** The gap that explains a pixel, in levels of a 24-bit depth buffer (the check script bounds the same number). */
	private static final double GAP_MAX = 32.0;
	private static final boolean VERBOSE = Boolean.getBoolean("viewshapes.verbose");
	private static final Color BACKGROUND = new Color(0.45f, 0.55f, 0.7f, 1.0f);

	/** A way to draw a case. */
	private enum Variant {
		FULL, ONLY, LIFTED, NODEPTH
	}

	/** One picture to take: a case, a variant, the facade or the view shapes. */
	private record Job(String name, Variant variant, boolean facade) {
		String key() {
			return this.name + "." + this.variant.name().toLowerCase() + "." + (this.facade ? "facade" : "shapes");
		}
	}

	/** How two pictures differ. */
	private record Diff(int pixels, int levels, int x0, int y0, int x1, int y1, List<int[]> at) {
		String describe() {
			return this.pixels == 0 ? "0px" : this.pixels + "px/" + this.levels + "levels/bbox=" + this.x0 + "," + this.y0 + "," + this.x1 + "," + this.y1;
		}
	}

	private final Path output;
	private final Map<String, Consumer<ShapePort>> cases = ViewShapesCheckCases.cases();
	private final List<Job> jobs = new ArrayList<>();
	private final Map<String, PixelData> pictures = new ConcurrentHashMap<>();
	private final ShapeRenderer terrain = new ShapeRenderer();
	private final ShapeRenderer shapes = new ShapeRenderer();
	private final Camera camera = new Camera();
	private final Matrix4f projection = Matrix4f.createMatrixPerspective(ViewShapesCheckApplication.FOV,
			(float) ViewShapesCheckApplication.WIDTH / ViewShapesCheckApplication.HEIGHT, 0.1f, 500.0f);
	private ResourceColored3DObject object;
	private boolean ready;
	private int job;
	private int frameOfJob;
	private RuntimeException failure;
	private boolean vulkan;
	private boolean facadeUsable;
	private Boolean passed;

	ViewShapesCheckApplication(final Path output) {
		this.output = output;
		setSize(new Vector2f(ViewShapesCheckApplication.WIDTH, ViewShapesCheckApplication.HEIGHT));
		this.camera.setPitch((float) Math.PI * 0.3f);
		this.camera.setPosition(new Vector3f(0, 10, 12));
	}

	@Override
	public void onCreate(final GaleContext context) {
		// the facade's object only where the facade runs: its program is an OpenGL one
		this.object = isFacadeUsable() ? ResourceColored3DObject.create() : null;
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
				this.facadeUsable = isFacadeUsable();
				System.out.println("view-shapes-check-run: " + (this.vulkan ? "VK_DEVICE=" : "GL_RENDERER=") + device.capabilities().deviceName());
				System.out.flush();
				for (final String name : this.cases.keySet()) {
					for (final Variant variant : this.vulkan ? new Variant[] { Variant.FULL } : Variant.values()) {
						if (this.facadeUsable) {
							this.jobs.add(new Job(name, variant, true));
						}
						this.jobs.add(new Job(name, variant, false));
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

	/** Whether the facade runs (OpenGL): the comparison with its shapes is made there only. It goes with the facade (R4.6h). */
	private static boolean isFacadeUsable() {
		return FacadeMode.isUsable();
	}

	/** One frame, as {@code Ege3DSceneWidget.onDraw} draws one: the facade given the projection, the terrain by the API, then the overlay. */
	private void drawJob(final Job current) {
		final PixelRect rect = new PixelRect(0, 0, ViewShapesCheckApplication.WIDTH, ViewShapesCheckApplication.HEIGHT);
		final SceneView view = new SceneView("default", this.camera, this.projection, rect);
		if (this.facadeUsable) {
			OpenGL.push();
			OpenGL.setMatrix(this.projection);
			OpenGL.setViewPort(new Vector2f(0, 0), new Vector2f(ViewShapesCheckApplication.WIDTH, ViewShapesCheckApplication.HEIGHT));
			OpenGL.clearColor(ViewShapesCheckApplication.BACKGROUND);
			OpenGL.clear(OpenGL.ClearFlag.clearFlag_colorBuffer);
			OpenGL.clear(OpenGL.ClearFlag.clearFlag_depthBuffer);
			// what the hand-off of the facade of ewol left for it (FacadeHandOff, deleted in lot R4.6f): the blend on with the automatic
			// function, the depth test off. The first facade draw of the frame inherits it, the editors' checker with it
			OpenGL.enable(Flag.flag_blend);
			OpenGL.blendFuncAuto();
			OpenGL.disable(Flag.flag_depthTest);
		}
		try (ViewPass pass = this.facadeUsable ? ViewPass.open(rect) : ViewPass.open(rect, ViewShapesCheckApplication.BACKGROUND)) {
			if (this.facadeUsable) {
				pass.begin();
				// what Environement.render hands the facade: the camera of the view
				OpenGL.setCameraMatrix(this.camera.getConvertionMatrix());
			}
			if (current.variant() != Variant.ONLY) {
				this.terrain.begin(pass, this.projection, this.camera.getConvertionMatrix());
				this.terrain.triangles(ViewShapesCheckCases.terrain(false), ViewShapesCheckCases.terrainColor(false), Matrix4f.IDENTITY, true, true);
				this.terrain.triangles(ViewShapesCheckCases.terrain(true), ViewShapesCheckCases.terrainColor(true), Matrix4f.IDENTITY, true, true);
				this.terrain.end();
			}
			final Consumer<ShapePort> shapesOfCase = this.cases.get(current.name());
			if (current.variant() == Variant.NODEPTH && this.facadeUsable) {
				// nothing tests: the facade's draw that does not test takes the state of its caller
				OpenGL.disable(Flag.flag_depthTest);
			}
			if (current.facade()) {
				final ShapePort port = ShapePort.of(this.object);
				primeBlend(port, current.name());
				shapesOfCase.accept(wrap(port, current.variant()));
			} else {
				try (ViewShapes.Scope scope = ViewShapes.open(this.shapes, pass, view)) {
					final ShapePort port = ShapePort.of(ViewShapes.create());
					primeBlend(port, current.name());
					shapesOfCase.accept(wrap(port, current.variant()));
				}
			}
		}
		if (this.facadeUsable) {
			OpenGL.disable(Flag.flag_depthTest);
			OpenGL.pop();
		}
	}

	/**
	 * The cases that start with {@link ViewShapesCheckCases#INHERIT} draw their first shape with the blend the hand-off left on. Every
	 * other case is preceded by a translucent triangle of no area, which makes the facade switch the blend off after it (as every
	 * translucent draw does): what is compared is then the shape, not the state it inherits. Both ways draw it, so that the order of
	 * their draws is the same.
	 */
	private static void primeBlend(final ShapePort port, final String name) {
		if (!name.startsWith(ViewShapesCheckCases.INHERIT)) {
			final Vector3f corner = new Vector3f(0.0f, -100.0f, 0.0f);
			port.drawTriangle(corner, corner, corner, Matrix4f.IDENTITY, new Color(0.0f, 0.0f, 0.0f, 0.5f));
		}
	}

	private static ShapePort wrap(final ShapePort port, final Variant variant) {
		return switch (variant) {
		case LIFTED -> ShapePort.lifted(port, ViewShapesCheckApplication.LIFT);
		case NODEPTH -> ShapePort.untested(port);
		default -> port;
		};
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
				write(picture(current, 1), current.name() + "-" + (current.facade() ? "facade" : "shapes") + ".png");
			}
		}
		for (final String name : this.cases.keySet()) {
			final StringBuilder line = new StringBuilder("view-shapes-check: CASE " + name);
			String gap = "";
			for (final Variant variant : Variant.values()) {
				final PixelData shapesPicture = picture(new Job(name, variant, false), 1);
				if (this.facadeUsable) {
					final PixelData facadePicture = picture(new Job(name, variant, true), 1);
					final Diff diff = compare(facadePicture, shapesPicture);
					line.append(' ').append(variant.name().toLowerCase()).append('=').append(diff.describe());
					if (variant == Variant.FULL && diff.pixels() != 0) {
						writeDiff(facadePicture, shapesPicture, name + "-diff.png");
						gap = gapOf(name, diff, this.facadeUsable ? compare(picture(new Job(name, Variant.ONLY, true), 1), picture(new Job(name, Variant.ONLY, false), 1)) : null);
					}
				} else {
					line.append(' ').append(variant.name().toLowerCase()).append("=drawn");
				}
			}
			System.out.println(line + (gap.isEmpty() ? "" : " " + gap));
		}
		System.out.flush();
		return ok;
	}

	/**
	 * What decides each pixel that differs ({@link DepthGap#gap}): the largest of the gaps between the pairs the depth test decides,
	 * in levels of a 24-bit depth buffer. A pixel with no such pair that also differs with no terrain (the <i>only</i> variant) and
	 * where two shapes are at a few levels is the tie of a shape with itself (the doubled first band of the sphere and of the capsule,
	 * Q-R4-23): counted as {@code self}, not as the terrain's. A pixel that is neither is {@code alone}.
	 */
	private String gapOf(final String name, final Diff diff, final Diff only) {
		final DepthGap gap = new DepthGap(ViewShapesCheckApplication.WIDTH, ViewShapesCheckApplication.HEIGHT, this.projection,
				this.camera.getConvertionMatrix());
		gap.addTriangles(ViewShapesCheckCases.terrain(false), Matrix4f.IDENTITY, true, true);
		gap.addTriangles(ViewShapesCheckCases.terrain(true), Matrix4f.IDENTITY, true, true);
		this.cases.get(name).accept(ShapePort.through(new ShapePort.Sink() {
			@Override
			public void triangles(final List<Vector3f> vertices, final Color color, final Matrix4f transformationMatrix,
					final boolean updateDepthBuffer, final boolean depthtest) {
				gap.addTriangles(vertices, transformationMatrix == null ? Matrix4f.IDENTITY : transformationMatrix, false, updateDepthBuffer);
			}

			@Override
			public void lines(final List<Vector3f> vertices, final Color color, final Matrix4f transformationMatrix, final boolean updateDepthBuffer,
					final boolean depthtest) {
				gap.addLines(vertices, transformationMatrix == null ? Matrix4f.IDENTITY : transformationMatrix, false, updateDepthBuffer);
			}
		}));
		final java.util.Set<Long> onlyPixels = new java.util.HashSet<>();
		if (only != null) {
			for (final int[] pixel : only.at()) {
				onlyPixels.add((long) pixel[1] * ViewShapesCheckApplication.WIDTH + pixel[0]);
			}
		}
		double largest = 0.0;
		int alone = 0;
		int self = 0;
		for (final int[] pixel : diff.at()) {
			final double between = gap.gap(pixel[0], pixel[1]);
			final double selfGap = gap.shapeGap(pixel[0], pixel[1]);
			if (VERBOSE && diff.pixels() < 40) {
				System.out.println("view-shapes-check: pixel " + name + " " + pixel[0] + "," + pixel[1] + " gap " + between + " shapes " + selfGap + " hits(levels)" + gap.describe(pixel[0], pixel[1]));
			}
			if (between >= 0.0 && between <= ViewShapesCheckApplication.GAP_MAX) {
				largest = Math.max(largest, between);
			} else if (selfGap >= 0.0 && selfGap <= ViewShapesCheckApplication.GAP_MAX
					&& onlyPixels.contains((long) pixel[1] * ViewShapesCheckApplication.WIDTH + pixel[0])) {
				self++;
			} else if (between < 0.0) {
				alone++;
			} else {
				largest = Math.max(largest, between);
			}
		}
		return String.format(java.util.Locale.ROOT, "gap=%.1flevels/self=%d/alone=%d", largest, self, alone);
	}

	private static Diff compare(final PixelData one, final PixelData other) {
		int pixels = 0;
		int levels = 0;
		int x0 = Integer.MAX_VALUE;
		int y0 = Integer.MAX_VALUE;
		int x1 = -1;
		int y1 = -1;
		final List<int[]> at = new ArrayList<>();
		for (int y = 0; y < one.height(); y++) {
			for (int x = 0; x < one.width(); x++) {
				final int offset = (y * one.width() + x) * 4;
				int largest = 0;
				for (int channel = 0; channel < 4; channel++) {
					largest = Math.max(largest, Math.abs((one.data()[offset + channel] & 0xff) - (other.data()[offset + channel] & 0xff)));
				}
				if (largest != 0) {
					pixels++;
					at.add(new int[] { x, y });
					levels = Math.max(levels, largest);
					x0 = Math.min(x0, x);
					y0 = Math.min(y0, y);
					x1 = Math.max(x1, x);
					y1 = Math.max(y1, y);
				}
			}
		}
		return new Diff(pixels, levels, x0, y0, x1, y1, at);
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

	/** The facade's picture faded, the pixels that differ in red. */
	private void writeDiff(final PixelData facade, final PixelData view, final String file) throws IOException {
		final BufferedImage image = new BufferedImage(facade.width(), facade.height(), BufferedImage.TYPE_INT_RGB);
		for (int y = 0; y < facade.height(); y++) {
			for (int x = 0; x < facade.width(); x++) {
				final int at = (y * facade.width() + x) * 4;
				boolean differs = false;
				for (int channel = 0; channel < 4; channel++) {
					differs |= facade.data()[at + channel] != view.data()[at + channel];
				}
				final int r = facade.data()[at] & 0xff;
				final int g = facade.data()[at + 1] & 0xff;
				final int b = facade.data()[at + 2] & 0xff;
				image.setRGB(x, y, differs ? 0xff0000 : (r / 4 + 191) << 16 | (g / 4 + 191) << 8 | b / 4 + 191);
			}
		}
		ImageIO.write(image, "png", this.output.resolve(file).toFile());
	}
}
