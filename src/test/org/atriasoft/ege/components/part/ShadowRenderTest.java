package org.atriasoft.ege.components.part;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.atriasoft.ege.Ege;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.WindowContext;
import org.atriasoft.gale.render.nil.NullBackendProvider;
import org.atriasoft.gale.resource.ResourceProgram;
import org.atriasoft.gale.window.headless.HeadlessWindow;
import org.junit.jupiter.api.Test;

/**
 * What the facade fallback of a component writes for the shadows (lot R4.4a, review): a program keeps the values of its last draw,
 * so a view drawn without shadows ({@code RenderOptions.withoutShadows()}: no shadow engine) must write zero casters, or a component
 * that was drawn in the main view first shows the main view's shadows in the inset.
 */
class ShadowRenderTest {
	/** A program that notes what is written into it, and never draws with it. */
	private static final class RecordingProgram extends ResourceProgram {
		final List<String> names = new ArrayList<>();
		final List<String> writes = new ArrayList<>();

		RecordingProgram() {
			super(new Uri("DATA", "wireColor.vert", "ege"), new Uri("DATA", "wireColor.frag", "ege"));
		}

		@Override
		public int getUniform(final String elementName) {
			this.names.add(elementName);
			return this.names.size() - 1;
		}

		@Override
		public void uniformInt(final int idElem, final int value1) {
			this.writes.add(this.names.get(idElem) + "=" + value1);
		}
	}

	@Test
	void aProgramInitialisedBeforeIsToldZeroCastersWhenTheViewHasNoShadowEngine() {
		final Throwable failure = ShadowRenderTest.runHeadless(() -> {
			final RecordingProgram program = new RecordingProgram();
			final ShadowRender render = new ShadowRender();
			render.init(program);
			render.bindForRendering(program, null);
			assertEquals(List.of("in_shadowCasterCount=0"), program.writes, "zero casters, and nothing of the main view's maps");
		});
		assertNull(failure, () -> String.valueOf(failure));
	}

	/** Runs {@code check} in the first frame of a headless application on the null device. */
	private static Throwable runHeadless(final Runnable check) {
		final GaleContext before = GaleContext.getContext();
		final String name = Thread.currentThread().getName();
		final Throwable[] failure = { null };
		final GaleApplication application = new GaleApplication() {
			@Override
			public void onDraw(final GaleContext context) {
				try {
					check.run();
				} catch (final RuntimeException | Error ex) {
					failure[0] = ex;
				}
				context.stop(failure[0] == null ? 0 : -1);
			}
		};
		application.setSize(new Vector2f(64, 64));
		try {
			Gale.init();
			Ege.init();
			final int code = assertTimeoutPreemptively(Duration.ofSeconds(60),
					() -> new WindowContext(application, new String[0], new NullBackendProvider(), new HeadlessWindow()).run());
			if (failure[0] == null && code != 0) {
				failure[0] = new AssertionError("exit code " + code);
			}
		} finally {
			Thread.currentThread().setName(name);
			GaleContext.setContext(before);
		}
		return failure[0];
	}
}
