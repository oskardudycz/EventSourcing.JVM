package io.eventdriven.testing.logging;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;

public final class CapturedLogs implements AutoCloseable {
    private final List<String> messages = new CopyOnWriteArrayList<>();
    private final List<Throwable> errors = new CopyOnWriteArrayList<>();
    private final LoggerContext context;
    private final LoggerConfig loggerConfig;
    private final LoggerConfig ownLoggerConfig;
    private final AbstractAppender appender;

    public CapturedLogs(Class<?> logger) {
        this(logger.getName());
    }

    public CapturedLogs(String loggerName) {
        this(loggerName, false);
    }

    /**
     * Captures what the loggers under {@code loggerName} log at error level, and keeps it off the console while
     * capturing, for a test that expects those errors.
     */
    public static CapturedLogs keptFromTheConsole(String loggerName) {
        return new CapturedLogs(loggerName, true);
    }

    private CapturedLogs(String loggerName, boolean keptFromTheConsole) {
        context = (LoggerContext) LogManager.getContext(false);
        var configuration = context.getConfiguration();
        if (keptFromTheConsole) {
            ownLoggerConfig = LoggerConfig.newBuilder()
                    .withLoggerName(loggerName)
                    .withLevel(Level.ERROR)
                    .withAdditivity(false)
                    .withConfig(configuration)
                    .build();
            configuration.addLogger(loggerName, ownLoggerConfig);
        } else ownLoggerConfig = null;
        loggerConfig = configuration.getLoggerConfig(loggerName);
        appender = new AbstractAppender("capture-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(LogEvent event) {
                if (!event.getLoggerName().startsWith(loggerName)) return;
                messages.add(event.getMessage().getFormattedMessage());
                if (event.getThrown() != null) errors.add(event.getThrown());
            }
        };
        appender.start();
        loggerConfig.addAppender(appender, Level.ALL, null);
        context.updateLoggers();
    }

    public List<String> messages() {
        return messages;
    }

    public List<Throwable> errors() {
        return errors;
    }

    @Override
    public void close() {
        loggerConfig.removeAppender(appender.getName());
        if (ownLoggerConfig != null) context.getConfiguration().removeLogger(ownLoggerConfig.getName());
        context.updateLoggers();
        appender.stop();
    }
}
