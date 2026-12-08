package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.atriasoft.ege.Component;
import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.components.ComponentRender;
import org.atriasoft.ege.components.part.RenderContext;
import org.atriasoft.ege.engines.EngineRender;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.nil.NullDevice;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * The warning of a component the render API does not draw: nothing while the view cannot be drawn into (a normal situation: an empty
 * pass, a view without projection), and one warning per class of component when its program is missing, however many instances and
 * frames there are.
 */
class ComponentRenderWarningTest {
	/** A component with no program: the render API never draws it. */
	abstract static class Base extends ComponentRender {
		int asked;

		@Override
		public void render(final RenderContext context) {
			this.asked++;
			apiDrawer(context);
		}

		@Override
		public void addFriendComponent(final Component component) {
		}

		@Override
		public void removeFriendComponent(final Component component) {
		}
	}

	static final class QuietKind extends Base {
	}

	static final class LoudKind extends Base {
	}

	static final class OtherLoudKind extends Base {
	}

	private static List<ILoggingEvent> warnings(final ListAppender<ILoggingEvent> appender) {
		return appender.list.stream().filter(event -> event.getLevel() == Level.WARN).toList();
	}

	private static void frame(final NullDevice device, final EngineRender engine, final Matrix4f projection, final Base... components) {
		try (Frame frame = device.beginFrame()) {
			engine.getSceneDraw().prepare(device, frame);
			try (ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 64, 64))) {
				final SceneDraw scene = engine.getSceneDraw();
				scene.begin(pass, new SceneView("main", new Camera(), projection, null), null);
				final RenderContext context = new RenderContext(null, null);
				context.setViewPass(pass);
				context.setScene(scene);
				try {
					for (final Base component : components) {
						component.render(context);
					}
				} finally {
					scene.end();
				}
			}
		}
	}

	@Test
	void aViewThatCannotBeDrawnIntoIsNoWarning() {
		final NullDevice device = MeshDrawerTest.device(MeshDrawerTest.litProgram("in_textureBase"));
		final EngineRender engine = new EngineRender(null);
		final QuietKind component = new QuietKind();
		final Logger logger = (Logger) LoggerFactory.getLogger(ComponentRender.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		try {
			// a view without projection, then a scene that was never begun
			for (int i = 0; i < 3; i++) {
				ComponentRenderWarningTest.frame(device, engine, null, component);
			}
			final RenderContext idle = new RenderContext(null, null);
			idle.setScene(engine.getSceneDraw());
			component.render(idle);
			assertEquals(4, component.asked);
			assertEquals(0, ComponentRenderWarningTest.warnings(appender).size(), "nothing is drawn yet, and that is no problem");
		} finally {
			logger.detachAppender(appender);
		}
	}

	@Test
	void aComponentWithNoProgramWarnsOncePerClass() {
		final NullDevice device = MeshDrawerTest.device(MeshDrawerTest.litProgram("in_textureBase"));
		final EngineRender engine = new EngineRender(null);
		final Matrix4f projection = Matrix4f.createMatrixPerspective(1.2f, 1.5f, 0.5f, 400f);
		final LoudKind first = new LoudKind();
		final LoudKind second = new LoudKind();
		final OtherLoudKind other = new OtherLoudKind();
		final Logger logger = (Logger) LoggerFactory.getLogger(ComponentRender.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		try {
			for (int i = 0; i < 3; i++) {
				ComponentRenderWarningTest.frame(device, engine, projection, first, second);
			}
			assertEquals(1, ComponentRenderWarningTest.warnings(appender).size(), "two instances, three frames: one warning for the class");
			ComponentRenderWarningTest.frame(device, engine, projection, other);
			assertEquals(2, ComponentRenderWarningTest.warnings(appender).size(), "another class is reported on its own");
		} finally {
			logger.detachAppender(appender);
		}
	}
}
