package org.atriasoft.ege.scenecheck;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;

/**
 * Not a unit test: the validation messages of the Vulkan device a scene of the scene check is drawn on, read from the log of
 * gale's messenger ({@code render.vk.VkDebugMessenger}, which logs each error and warning of the validation layer it counts
 * at the level of its severity). What gale's {@code VkValidationWatch} counts for {@code render-api-check} (a test class of
 * gale, which ege cannot see): every warning and error, the loader's notes on the implicit layers the script turns off
 * aside. Attached before {@code Gale.run}, read once it returned: the messages of the instance's destruction are counted.
 */
final class ValidationLog extends AppenderBase<ILoggingEvent> {
	/** The logger of gale's messenger. */
	private static final String MESSENGER = "org.atriasoft.gale.render.vk.VkDebugMessenger";
	/** The loader's note on the implicit layers the scripts turn off (VK_LOADER_LAYERS_DISABLE): not a problem. */
	private static final String LOADER_FILTER = "forced disabled because name matches filter of env var 'VK_LOADER_LAYERS_DISABLE'";

	private final List<String> problems = new ArrayList<>();

	private ValidationLog() {
	}

	/**
	 * Count the warnings and errors of gale's messenger from now on.
	 * @return the count
	 */
	static ValidationLog attach() {
		final Logger logger = (Logger) LoggerFactory.getLogger(ValidationLog.MESSENGER);
		final ValidationLog log = new ValidationLog();
		log.setContext(logger.getLoggerContext());
		log.setName("scene-check-validation");
		log.start();
		logger.addAppender(log);
		return log;
	}

	@Override
	protected void append(final ILoggingEvent event) {
		if (!event.getLevel().isGreaterOrEqual(Level.WARN)) {
			return;
		}
		final String message = event.getFormattedMessage();
		if (message != null && message.contains(ValidationLog.LOADER_FILTER)) {
			return;
		}
		synchronized (this.problems) {
			this.problems.add(event.getLevel() + " " + message);
		}
	}

	/**
	 * The warnings and errors received, but the loader's notes on the layers turned off.
	 * @return a copy, the oldest first
	 */
	List<String> problems() {
		synchronized (this.problems) {
			return List.copyOf(this.problems);
		}
	}
}
