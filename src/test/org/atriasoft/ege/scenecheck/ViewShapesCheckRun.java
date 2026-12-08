package org.atriasoft.ege.scenecheck;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import org.atriasoft.ege.Ege;
import org.atriasoft.etk.Uri;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.render.DebugSetting;

/**
 * Not a unit test: draws the shapes of the editors both ways and measures the difference ({@link ViewShapesCheckApplication}), on
 * the backend and the window the properties choose (OpenGL in an AWT window under Xvfb: the facade and {@code ViewShapes}, compared;
 * Vulkan without a window: {@code ViewShapes} alone, with the validation layer under {@code -Dgale.debug=true}). Argument: the
 * folder the pictures and the measures go to; the others go to {@code Gale.run}. Prints a line for each case
 * ({@code view-shapes-check: CASE ...}) and {@code view-shapes-check-run: PASS} or {@code FAIL}. Run by {@code tools/view-shapes-check.sh}.
 */
public final class ViewShapesCheckRun {
	private ViewShapesCheckRun() {
	}

	public static void main(final String[] args) {
		if (args.length < 1) {
			System.err.println("usage: ViewShapesCheckRun OUTDIR [gale arguments]");
			System.exit(2);
		}
		Gale.init();
		Ege.init();
		Uri.setGroup("DATA", "data");
		Uri.setApplication(ViewShapesCheckRun.class, "resources/sceneCheck");
		final ViewShapesCheckApplication application = new ViewShapesCheckApplication(Path.of(args[0]));
		final ValidationLog validation = ValidationLog.attach();
		final int status = Gale.run(application, Arrays.copyOfRange(args, 1, args.length));
		if (!SceneCheckRun.HEADLESS) {
			// an AWT window ends the process itself: the verdict was given by onDestroy
			return;
		}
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
		ViewShapesCheckRun.verdict(passed);
	}

	/**
	 * The verdict and the end of the process.
	 * @param passed whether the check ran
	 */
	static void verdict(final boolean passed) {
		System.out.println(passed ? "view-shapes-check-run: PASS" : "view-shapes-check-run: FAIL");
		System.out.flush();
		Runtime.getRuntime().halt(passed ? 0 : 1);
	}
}
