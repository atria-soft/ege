package org.atriasoft.ege.scenecheck;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

import javax.imageio.ImageIO;

import org.atriasoft.ege.Environement;
import org.atriasoft.ege.render.SceneView;
import org.atriasoft.ege.render.ViewPass;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.backend3d.OpenGL.Flag;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.WindowTarget;

/**
 * A gale application without ewol that draws one fixed scene of ege ({@link SceneCheckScene}) through the passes of its
 * {@code Environement} as {@code Ege3DSceneWidget} does (a {@link SceneView} with its own projection and rectangle, the passes
 * ahead of the view, one {@link ViewPass} for the view, the passes after it), a few frames, and captures the window at the last
 * one (gale/doc/RENDER_R4.md sections 5.1 and 3.9). Where the facade runs (OpenGL) it also gets the projection, the viewport and
 * the clear of the view, as a caller of the facade gives them; elsewhere (Vulkan) the pass of the view clears it. It writes the
 * picture as a PNG; {@code tools/scene-check.sh} records and compares them.
 */
public final class SceneCheckApplication extends GaleApplication {
	private static final int FRAMES = 3;
	/** The time given to the engines at each draw, in milliseconds. */
	private static final long DELTA_MILLI = 20;

	private final String sceneName;
	private SceneCheckScene scene;
	private final Path output;
	private final int width;
	private final int height;
	private final AtomicReference<PixelData> window = new AtomicReference<>();
	private boolean ready;
	private int drawn;
	private RuntimeException failure;
	/** Whether the scene is drawn on a Vulkan device. */
	private boolean vulkan;
	/** Whether the picture was written, once the application ended; null before. */
	private Boolean passed;

	SceneCheckApplication(final String sceneName, final Path output) {
		this.sceneName = sceneName;
		this.output = output;
		this.width = SceneCheckScene.widthOf(sceneName);
		this.height = SceneCheckScene.heightOf(sceneName);
		setSize(new Vector2f(this.width, this.height));
	}

	@Override
	public void onCreate(final GaleContext context) {
		// the resources of the scene need the context of gale
		this.scene = new SceneCheckScene(this.sceneName);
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
			if (this.drawn == 0) {
				// the picture is only reproducible on the software renderers of Mesa (llvmpipe, lavapipe): tools/scene-check.sh reads this line
				final RenderDevice device = context.getRenderDevice();
				this.vulkan = "vulkan".equals(device.capabilities().backend());
				System.out.println("scene-check-run: " + (this.vulkan ? "VK_DEVICE=" : "GL_RENDERER=") + device.capabilities().deviceName());
				// the samples of the window the scene is drawn in: tools/scene-check.sh requires the ones it asked for (a picture of
				// 4 samples that is the one of 1 sample would pass a comparison of the two)
				final WindowTarget target = frame.window();
				System.out.println("scene-check-run: SAMPLES=" + (target == null ? "none" : String.valueOf(target.samples())));
				System.out.flush();
			}
			drawScene();
			this.drawn++;
			if (this.drawn == SceneCheckApplication.FRAMES) {
				frame.captureWindow(this.window::set);
			}
		} catch (final RuntimeException ex) {
			this.failure = ex;
			throw ex;
		}
		if (this.drawn >= SceneCheckApplication.FRAMES) {
			context.stop();
		} else {
			markDrawingIsNeeded();
		}
	}

	private void drawScene() {
		final int width = this.width;
		final int height = this.height;
		final Environement env = this.scene.environment();
		final PixelRect rect = new PixelRect(0, 0, width, height);
		final SceneView view = new SceneView(SceneCheckScene.CAMERA, env.getCamera(SceneCheckScene.CAMERA), this.scene.projection(), rect);
		@SuppressWarnings("deprecation")
		final boolean facade = SceneView.facadeUsable();
		if (facade) {
			// what a caller of the facade gives it: the projection, the viewport
			OpenGL.push();
			OpenGL.setMatrix(view.projection());
			OpenGL.setViewPort(new Vector2f(0, 0), new Vector2f(width, height));
		}
		// the passes ahead of the view first: their depth passes stay out of the pass of the view
		env.renderAhead(view);
		if (facade) {
			OpenGL.clearColor(this.scene.background());
			OpenGL.clear(OpenGL.ClearFlag.clearFlag_colorBuffer);
			OpenGL.clear(OpenGL.ClearFlag.clearFlag_depthBuffer);
			OpenGL.enable(Flag.flag_depthTest);
		}
		// without the facade the pass of the view clears it (colour and depth) as it opens
		try (ViewPass pass = facade ? ViewPass.open(rect) : ViewPass.open(rect, this.scene.background())) {
			env.render(SceneCheckApplication.DELTA_MILLI, view, pass);
			this.scene.drawCaller();
			env.renderAfter(SceneCheckApplication.DELTA_MILLI, view, pass);
		}
		if (facade) {
			OpenGL.disable(Flag.flag_depthTest);
			OpenGL.pop();
		}
	}

	/**
	 * Whether the scene was drawn on a Vulkan device.
	 * @return false before the first frame
	 */
	boolean vulkan() {
		return this.vulkan;
	}

	/**
	 * Whether the picture was written.
	 * @return null when the application did not end
	 */
	Boolean passed() {
		return this.passed;
	}

	@Override
	public void onDestroy(final GaleContext context) {
		// the capture is delivered before onDestroy at the latest
		boolean passed = this.failure == null;
		final PixelData pixels = this.window.get();
		if (this.failure != null) {
			System.out.println("FAIL a frame failed: " + this.failure);
		}
		if (pixels == null) {
			System.out.println("FAIL the window was not captured");
			passed = false;
		} else if (pixels.format() != TextureFormat.RGBA8 || pixels.width() != this.width || pixels.height() != this.height) {
			System.out.println("FAIL the capture is " + pixels.width() + "x" + pixels.height() + " " + pixels.format() + ", "
					+ this.width + "x" + this.height + " RGBA8 expected");
			passed = false;
		} else {
			try {
				write(pixels);
			} catch (final IOException | RuntimeException ex) {
				ex.printStackTrace(System.out);
				passed = false;
			}
		}
		this.passed = passed;
		if (SceneCheckRun.HEADLESS) {
			// no window: Gale.run returns once the device is closed, the run gives the verdict with its validation messages
			return;
		}
		// an AWT window ends the process itself and Gale.run returned at once: the verdict is given here
		SceneCheckRun.verdict(passed);
	}

	/** The picture as an opaque PNG: the alpha of the window is not part of the scene. */
	private void write(final PixelData pixels) throws IOException {
		final BufferedImage image = new BufferedImage(pixels.width(), pixels.height(), BufferedImage.TYPE_INT_RGB);
		final ByteBuffer data = ByteBuffer.wrap(pixels.data());
		for (int y = 0; y < pixels.height(); y++) {
			for (int x = 0; x < pixels.width(); x++) {
				final int at = (y * pixels.width() + x) * 4;
				image.setRGB(x, y, (data.get(at) & 0xff) << 16 | (data.get(at + 1) & 0xff) << 8 | data.get(at + 2) & 0xff);
			}
		}
		Files.createDirectories(this.output.toAbsolutePath().getParent());
		ImageIO.write(image, "png", this.output.toFile());
	}
}
