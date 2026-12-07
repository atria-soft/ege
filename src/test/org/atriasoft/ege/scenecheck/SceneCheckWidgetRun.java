package org.atriasoft.ege.scenecheck;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import javax.imageio.ImageIO;

import org.atriasoft.ege.Ege;
import org.atriasoft.ege.widget.Ege3DSceneWidget;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.ewol.Ewol;
import org.atriasoft.ewol.widget.Alignment;
import org.atriasoft.ewol.widget.Column;
import org.atriasoft.ewol.widget.Label;
import org.atriasoft.ewol.widget.Row;
import org.atriasoft.ewol.widget.Stack;
import org.atriasoft.ewol.widget.Window;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.backend3d.FrameCapture;

/**
 * The scene {@code widget} of the scene check (lot R4.2a of gale/doc/RENDER_R4_EWOL.md): an {@link Ege3DSceneWidget} in a window of
 * ewol, as the editors and the game put one. The window is 640x360 pixels; the widget is at its bottom left corner (the one place its
 * viewport is right today, section 1.5 of the design), 480 pixels wide and the whole height, with a label over it (the first child of a Stack is on top); to its right a panel
 * of labels and a button. The view is the one of the scene {@code materials} without the tree and the lamp ({@link SceneCheckScene}).
 * It opens a window: it runs only through {@code tools/scene-check.sh}. Two pictures of the window are taken three frames apart and
 * must be the same, to the pixel; the second is written.
 */
final class SceneCheckWidgetRun {
	/** The width of the window, pixels. */
	static final int WINDOW_WIDTH = 640;
	/** The height of the window, pixels. */
	static final int WINDOW_HEIGHT = 360;
	/** The width of the 3D widget, pixels (the window less the panel on its right). */
	static final int WIDGET_WIDTH = 480;
	/** The frames drawn before the first picture: the programs are made, the layout settled. */
	private static final int WARMUP = 8;
	private static final int GAP = 3;

	private SceneCheckWidgetRun() {}

	/** The 3D widget of the scene: the environment of the scene check, a perspective of the scene's field of view, nothing updated by the clock. */
	private static final class View extends Ege3DSceneWidget {
		View(final SceneCheckScene scene) {
			this.env = scene.environment();
			this.mainView = this.env.getCamera(Ege3DSceneWidget.CAMERA);
		}

		@Override
		protected void onRegenerateDisplay() {
			// no env.periodicCall(): the engines would move by the wall clock
			consumeRedraw();
			requestRedraw();
		}
	}

	private static final class CheckedWindow extends Window {
		private final Path file;
		private int frames = 0;
		private BufferedImage first;

		CheckedWindow(final Path file, final SceneCheckScene scene) {
			this.file = file;
			final View view = new View(scene);
			view.setStretch(true);
			final Label caption = Label.create("3D view");
			caption.align(Alignment.TOP_LEFT);
			final Stack stack = Stack.create().add(caption, view);
			stack.grow();
			final Column panel = Column.of(Label.title("Panel"), Label.create("Right of the view"), Label.muted("Some text"),
					org.atriasoft.ewol.widget.Button.primary("A button")).gap(8).padding(8);
			panel.width(WINDOW_WIDTH - WIDGET_WIDTH);
			setContent(Row.of(stack, panel));
			every(Duration.ofMillis(50), this::requestRedrawTree);
		}

		@Override
		protected void onRegenerateDisplay() {
			super.onRegenerateDisplay();
			this.frames++;
			if (this.frames == WARMUP) {
				FrameCapture.request(image -> this.first = image);
			} else if (this.frames == WARMUP + GAP) {
				FrameCapture.request(this::second);
			}
		}

		private void second(final BufferedImage image) {
			boolean passed = false;
			try {
				System.out.println("scene-check-run: GL_RENDERER=" + Gale.getContext().getRenderDevice().capabilities().deviceName());
				if (this.first == null || image.getWidth() != WINDOW_WIDTH || image.getHeight() != WINDOW_HEIGHT) {
					System.out.println("FAIL the pictures are missing or not " + WINDOW_WIDTH + "x" + WINDOW_HEIGHT);
				} else if (!same(this.first, image)) {
					System.out.println("FAIL the two draws of the scene differ");
				} else {
					final BufferedImage rgb = new BufferedImage(WINDOW_WIDTH, WINDOW_HEIGHT, BufferedImage.TYPE_INT_RGB);
					for (int y = 0; y < WINDOW_HEIGHT; y++) {
						for (int x = 0; x < WINDOW_WIDTH; x++) {
							rgb.setRGB(x, y, image.getRGB(x, y) & 0xFFFFFF);
						}
					}
					Files.createDirectories(this.file.toAbsolutePath().getParent());
					ImageIO.write(rgb, "png", this.file.toFile());
					passed = true;
				}
			} catch (final IOException | RuntimeException ex) {
				ex.printStackTrace(System.out);
			}
			SceneCheckRun.verdict(passed);
		}

		private static boolean same(final BufferedImage a, final BufferedImage b) {
			for (int y = 0; y < a.getHeight(); y++) {
				for (int x = 0; x < a.getWidth(); x++) {
					if (a.getRGB(x, y) != b.getRGB(x, y)) {
						return false;
					}
				}
			}
			return true;
		}
	}

	/**
	 * Draw the scene in a window of ewol and write its picture.
	 * @param file the PNG to write
	 */
	static void run(final Path file) {
		Ewol.init();
		Ege.init();
		Uri.setGroup("DATA", "data");
		Uri.setApplication(SceneCheckRun.class, "resources/sceneCheck");
		Ewol.run(new String[0], context -> {
			context.setSize(new Vector2f(WINDOW_WIDTH, WINDOW_HEIGHT));
			context.show(new CheckedWindow(file, new SceneCheckScene("widget")));
		});
	}
}
