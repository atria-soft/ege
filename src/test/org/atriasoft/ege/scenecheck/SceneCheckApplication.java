package org.atriasoft.ege.scenecheck;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

import javax.imageio.ImageIO;

import org.atriasoft.ege.render.ViewPass;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.backend3d.OpenGL.Flag;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.TextureFormat;

/**
 * A gale application without ewol that draws one fixed scene of ege ({@link SceneCheckScene}) through {@code Environement} the
 * way a caller of ege does today (the facade's matrix stack for the projection, the shadow maps drawn before the view, one
 * {@link ViewPass} for the view), a few frames, and captures the window at the last one (gale/doc/RENDER_R4.md section 5.1).
 * It writes the picture as a PNG; {@code tools/scene-check.sh} records and compares them.
 */
public final class SceneCheckApplication extends GaleApplication {
	private static final int FRAMES = 3;

	private final String sceneName;
	private SceneCheckScene scene;
	private final Path output;
	private final int width;
	private final int height;
	private final AtomicReference<PixelData> window = new AtomicReference<>();
	private boolean ready;
	private int drawn;
	private RuntimeException failure;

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
				// the picture is only reproducible on the software OpenGL of Mesa: tools/scene-check.sh reads this line
				System.out.println("scene-check-run: GL_RENDERER=" + context.getRenderDevice().capabilities().deviceName());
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
		OpenGL.push();
		OpenGL.setMatrix(this.scene.projection());
		OpenGL.setViewPort(new Vector2f(0, 0), new Vector2f(width, height));
		// the shadow maps first: their depth passes stay out of the pass of the view
		this.scene.environment().renderShadowMaps(SceneCheckScene.CAMERA);
		OpenGL.clearColor(this.scene.background());
		OpenGL.clear(OpenGL.ClearFlag.clearFlag_colorBuffer);
		OpenGL.clear(OpenGL.ClearFlag.clearFlag_depthBuffer);
		OpenGL.enable(Flag.flag_depthTest);
		try (ViewPass view = ViewPass.open(new PixelRect(0, 0, width, height))) {
			this.scene.environment().render(20, SceneCheckScene.CAMERA, view);
			this.scene.drawCaller();
		}
		OpenGL.disable(Flag.flag_depthTest);
		OpenGL.pop();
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
		System.out.println(passed ? "scene-check-run: PASS" : "scene-check-run: FAIL");
		System.out.flush();
		Runtime.getRuntime().halt(passed ? 0 : 1);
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
