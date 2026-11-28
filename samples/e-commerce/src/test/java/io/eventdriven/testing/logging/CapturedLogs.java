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
    private final LoggerConfig loggerConfig;
    private final AbstractAppender appender;

    public CapturedLogs(Class<?> logger) {
        this(logger.getName());
    }

    public CapturedLogs(String loggerName) {
        loggerConfig = ((LoggerContext) LogManager.getContext(false))
                .getConfiguration()
                .getLoggerConfig(loggerName);
        appender = new AbstractAppender("capture-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(LogEvent event) {
                if (event.getLoggerName().equals(loggerName))
                    messages.add(event.getMessage().getFormattedMessage());
            }
        };
        appender.start();
        loggerConfig.addAppender(appender, Level.ALL, null);
    }

    public List<String> messages() {
        return messages;
    }

    @Override
    public void close() {
        loggerConfig.removeAppender(appender.getName());
        appender.stop();
    }
}
