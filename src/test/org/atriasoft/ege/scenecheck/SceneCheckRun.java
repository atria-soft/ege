package org.atriasoft.ege.scenecheck;

import java.nio.file.Path;
import java.util.Arrays;

import org.atriasoft.ege.Ege;
import org.atriasoft.etk.Uri;
import org.atriasoft.gale.Gale;

/**
 * Not a unit test: draws one scene of the scene check through {@code Gale.run} on the backend and the window the properties
 * choose (OpenGL in an AWT window by default, so under Xvfb for {@code tools/scene-check.sh}) and writes its picture.
 * Arguments: the scene ({@link SceneCheckScene#NAMES}), the PNG to write; the others go to {@code Gale.run}. Prints
 * {@code scene-check-run: PASS} and ends with 0 when the picture was written.
 */
public final class SceneCheckRun {
	private SceneCheckRun() {
	}

	public static void main(final String[] args) {
		if (args.length < 2 || !SceneCheckScene.NAMES.contains(args[0])) {
			System.err.println("usage: SceneCheckRun SCENE FILE.png (scenes: " + SceneCheckScene.NAMES + ")");
			System.exit(2);
		}
		Gale.init();
		Ege.init();
		Uri.setGroup("DATA", "data");
		Uri.setApplication(SceneCheckRun.class, "resources/sceneCheck");
		final SceneCheckApplication application = new SceneCheckApplication(args[0], Path.of(args[1]));
		final int status = Gale.run(application, Arrays.copyOfRange(args, 2, args.length));
		// an AWT window ends the process itself (the application halts at its end) and Gale.run returns at once; a window
		// that does not return only ends here
		if ("headless".equals(System.getProperty("gale.window"))) {
			System.exit(status);
		}
	}
}
