package org.atriasoft.ege.engines;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;

import org.atriasoft.ege.Environement;
import org.atriasoft.ege.celestial.CelestialSystem;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/** The thumbnails of the shadow maps warn once, not at every frame, when the pass of a view is missing. */
class TestEngineShadowThumbnailsWarning {
	@Test
	void withoutThePassOfAViewTheThumbnailsWarnOnceNotPerFrame() throws ReflectiveOperationException {
		final EngineShadow shadow = new EngineShadow(new Environement(), new CelestialSystem());
		// a caster whose maps are ready (the depth passes need a device: the state is set as they would leave it)
		final Field active = EngineShadow.class.getDeclaredField("activeShadowCasterCount");
		active.setAccessible(true);
		active.setInt(shadow, 1);
		final Logger logger = (Logger) LoggerFactory.getLogger(EngineShadow.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		try {
			for (int i = 0; i < 5; i++) {
				shadow.renderDebugThumbnails();
			}
		} finally {
			logger.detachAppender(appender);
		}
		assertEquals(1L, appender.list.stream().filter(event -> event.getLevel() == Level.WARN).count(), "one warning for five frames");
	}
}
