package org.atriasoft.ege.scenecheck;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import org.atriasoft.ege.Ege;
import org.atriasoft.etk.Uri;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.render.DebugSetting;

/**
 * Not a unit test: draws one scene of the scene check through {@code Gale.run} on the backend and the window the properties
 * choose (OpenGL in the SDL3 window by default, so under Xvfb for {@code tools/scene-check.sh}; Vulkan without a window for
 * {@code tools/scene-check.sh --backend vulkan}: {@code -Dgale.backend=vulkan -Dgale.window=headless}) and writes its picture.
 * Arguments: the scene ({@link SceneCheckScene#NAMES}), the PNG to write; the others go to {@code Gale.run}. Prints
 * {@code scene-check-run: PASS} and ends with 0 when the picture was written. Without a window {@code Gale.run} returns once the
 * device is closed: the verdict is given then, and under {@code -Dgale.debug=true} on Vulkan it also requires 0 validation
 * message from the whole run ({@link ValidationLog}: the loader's notes on the implicit layers the script turns off aside).
 */
public final class SceneCheckRun {
	/** Whether the run has no window ({@code -Dgale.window=headless}): {@code Gale.run} returns at its end. */
	static final boolean HEADLESS = "headless".equals(System.getProperty("gale.window"));

	private SceneCheckRun() {
	}

	public static void main(final String[] args) {
		if (args.length < 2 || !SceneCheckScene.NAMES.contains(args[0])) {
			System.err.println("usage: SceneCheckRun SCENE FILE.png (scenes: " + SceneCheckScene.NAMES + ")");
			System.exit(2);
		}
		if ("widget".equals(args[0]) || "widgetoff".equals(args[0])) {
			// a window of ewol with a 3D widget in it: its own application (gale/doc/RENDER_R4_EWOL.md section 4.2)
			SceneCheckWidgetRun.run(Path.of(args[1]), "widgetoff".equals(args[0]));
			return;
		}
		Gale.init();
		Ege.init();
		Uri.setGroup("DATA", "data");
		Uri.setApplication(SceneCheckRun.class, "resources/sceneCheck");
		final SceneCheckApplication application = new SceneCheckApplication(args[0], Path.of(args[1]));
		final ValidationLog validation = ValidationLog.attach();
		final int status = Gale.run(application, Arrays.copyOfRange(args, 2, args.length));
		// with a screen the application gave the verdict and halted the process at its end (SceneCheckRun.verdict): nothing is left to do here
		if (!SceneCheckRun.HEADLESS) {
			return;
		}
		// no window: Gale.run returned with the device and its instance closed
		boolean passed = status == 0 && Boolean.TRUE.equals(application.passed());
		if (status != 0 || application.passed() == null) {
			System.out.println("FAIL Gale.run ended with " + status + (application.passed() == null ? ", the application did not end" : ""));
		}
		if (application.vulkan() && DebugSetting.enabled()) {
			final List<String> problems = validation.problems();
			if (problems.isEmpty()) {
				System.out.println("validation: 0 message from the instance to its destruction");
			} else {
				System.out.println("FAIL " + problems.size() + " validation messages: " + problems);
				passed = false;
			}
		}
		SceneCheckRun.verdict(passed);
	}

	/**
	 * The verdict and the end of the process.
	 * @param passed whether the scene was drawn and written
	 */
	static void verdict(final boolean passed) {
		System.out.println(passed ? "scene-check-run: PASS" : "scene-check-run: FAIL");
		System.out.flush();
		Runtime.getRuntime().halt(passed ? 0 : 1);
	}
}
