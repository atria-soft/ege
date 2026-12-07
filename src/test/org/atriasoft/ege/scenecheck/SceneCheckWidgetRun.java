package org.atriasoft.ege.scenecheck;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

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
import org.atriasoft.gale.render.DebugSetting;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.RenderDevice;

/**
 * The scenes {@code widget} and {@code widgetoff} of the scene check (lots R4.2a and R4.2g of gale/doc/RENDER_R4_EWOL.md): an
 * {@link Ege3DSceneWidget} in a window of ewol, as the editors and the game put one.
 * <ul>
 * <li>{@code widget}: the window is 640x360 pixels; the widget is at its bottom left corner (the one place its viewport was right
 * before R4.2g, section 1.5 of the design), 480 pixels wide and the whole height, with a label over it (the first child of a Stack
 * is on top); to its right a panel of labels and a button;</li>
 * <li>{@code widgetoff}: the same widget (480x360, the same label over it, so the same view) away from every corner: the window is
 * 640x400, a panel of 160 pixels on its left, a bar of 40 pixels under it. The widget is at (160, 40) from the bottom left: its view
 * must be the one of {@code widget}, pixel for pixel, moved by that offset ({@code tools/scene-check.sh} checks it).</li>
 * </ul>
 * The view is the one of the scene {@code materials} without the tree and the lamp ({@link SceneCheckScene}).
 * It opens a window: it runs only through {@code tools/scene-check.sh}. Two pictures of the window are taken three frames apart and
 * must be the same, to the pixel; the second is written.
 */
final class SceneCheckWidgetRun {
	/** The validation messages of the Vulkan device, counted from before the window opens. */
	private static ValidationLog VALIDATION;
	/** The width of the window, pixels. */
	static final int WINDOW_WIDTH = 640;
	/** The height of the window of {@code widget}, pixels. */
	static final int WINDOW_HEIGHT = 360;
	/** The width of the 3D widget, pixels (the window less the panel on its right). */
	static final int WIDGET_WIDTH = 480;
	/** The height of the 3D widget of both scenes, pixels. */
	static final int WIDGET_HEIGHT = 360;
	/** The width of the panel on the left of the view of {@code widgetoff}, pixels. */
	static final int LEFT_PANEL = 160;
	/** The height of the bar under the view of {@code widgetoff}, pixels. */
	static final int BOTTOM_BAR = 40;
	/** The frames drawn before the first picture: the programs are made, the layout settled. */
	private static final int WARMUP = 8;
	private static final int GAP = 3;

	/** The samples of the window, read in a frame by the view (0 before the first). */
	private static volatile int samples;

	private SceneCheckWidgetRun() {}

	/** The 3D widget of the scene: the environment of the scene check, a perspective of the scene's field of view, nothing updated by the clock. */
	private static final class View extends Ege3DSceneWidget {
		View(final SceneCheckScene scene) {
			this.env = scene.environment();
			this.mainView = this.env.getCamera(Ege3DSceneWidget.CAMERA);
		}

		@Override
		protected void onDraw() {
			super.onDraw();
			final Frame frame = Gale.getContext().getFrame();
			if (frame != null && frame.window() != null) {
				SceneCheckWidgetRun.samples = frame.window().samples();
			}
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
		private final int windowHeight;
		private final View view;
		private int frames = 0;
		private BufferedImage first;

		CheckedWindow(final Path file, final SceneCheckScene scene, final boolean awayFromTheCorner) {
			this.file = file;
			this.windowHeight = awayFromTheCorner ? WIDGET_HEIGHT + BOTTOM_BAR : WINDOW_HEIGHT;
			this.view = new View(scene);
			this.view.setStretch(true);
			final Label caption = Label.create("3D view");
			caption.align(Alignment.TOP_LEFT);
			final Stack stack = Stack.create().add(caption, this.view);
			stack.grow();
			if (awayFromTheCorner) {
				// a panel on the left of the view and a bar under it: the view is at neither the left nor the bottom of the window
				final Column left = Column.of(Label.title("Panel"), Label.create("Left of the view"), Label.muted("Some text"),
						org.atriasoft.ewol.widget.Button.primary("A button")).gap(8).padding(8);
				left.width(LEFT_PANEL);
				final Row middle = Row.of(left, stack);
				middle.grow();
				final Row bar = Row.of(Label.create("Bar under the view"));
				bar.height(BOTTOM_BAR);
				setContent(Column.of(middle, bar));
			} else {
				final Column panel = Column.of(Label.title("Panel"), Label.create("Right of the view"), Label.muted("Some text"),
						org.atriasoft.ewol.widget.Button.primary("A button")).gap(8).padding(8);
				panel.width(WINDOW_WIDTH - WIDGET_WIDTH);
				setContent(Row.of(stack, panel));
			}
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
				final RenderDevice device = Gale.getContext().getRenderDevice();
				final boolean vulkan = "vulkan".equals(device.capabilities().backend());
				// the picture is only reproducible on the software renderers of Mesa: tools/scene-check.sh reads these lines
				System.out.println("scene-check-run: " + (vulkan ? "VK_DEVICE=" : "GL_RENDERER=") + device.capabilities().deviceName());
				System.out.println("scene-check-run: SAMPLES=" + (samples == 0 ? "none" : String.valueOf(samples)));
				System.out.println("scene-check-run: VIEW=" + this.view.getOrigin() + " " + this.view.getSize());
				if (this.first == null || image.getWidth() != WINDOW_WIDTH || image.getHeight() != this.windowHeight) {
					System.out.println("FAIL the pictures are missing or not " + WINDOW_WIDTH + "x" + this.windowHeight);
				} else if (!same(this.first, image)) {
					System.out.println("FAIL the two draws of the scene differ");
				} else {
					final BufferedImage rgb = new BufferedImage(WINDOW_WIDTH, this.windowHeight, BufferedImage.TYPE_INT_RGB);
					for (int y = 0; y < this.windowHeight; y++) {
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
			if (passed && vulkanDebug()) {
				// the process ends with the verdict, before the device is destroyed: the messages up to here are the ones counted
				final List<String> problems = VALIDATION.problems();
				if (problems.isEmpty()) {
					System.out.println("validation: 0 message from the instance to the second picture");
				} else {
					System.out.println("FAIL " + problems.size() + " validation messages: " + problems);
					passed = false;
				}
			}
			SceneCheckRun.verdict(passed);
		}

		private static boolean vulkanDebug() {
			return DebugSetting.enabled() && "vulkan".equals(Gale.getContext().getRenderDevice().capabilities().backend());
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
	 * @param awayFromTheCorner {@code false} for the scene {@code widget} (the view at the bottom left), {@code true} for
	 *            {@code widgetoff}
	 */
	static void run(final Path file, final boolean awayFromTheCorner) {
		VALIDATION = ValidationLog.attach();
		Ewol.init();
		Ege.init();
		Uri.setGroup("DATA", "data");
		Uri.setApplication(SceneCheckRun.class, "resources/sceneCheck");
		Ewol.run(new String[0], context -> {
			context.setSize(new Vector2f(WINDOW_WIDTH, awayFromTheCorner ? WIDGET_HEIGHT + BOTTOM_BAR : WINDOW_HEIGHT));
			context.show(new CheckedWindow(file, new SceneCheckScene(awayFromTheCorner ? "widgetoff" : "widget"), awayFromTheCorner));
		});
	}
}
