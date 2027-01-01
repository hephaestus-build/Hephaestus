package de.tum.cit.aet.hephaestus.platform.telemetry.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.LoggerFactory;

/** The records that one class logs while this capture is open. */
public final class LogCapture implements AutoCloseable {

    private final Logger logger;
    private final @Nullable Level previousLevel;
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>() {
        @Override
        protected void append(ILoggingEvent event) {
            // The event reads its log context when it is first asked, so ask on the thread that logs.
            event.prepareForDeferredProcessing();
            super.append(event);
        }
    };

    public LogCapture(Class<?> source) {
        this(source.getName());
    }

    /** Also captures the records of {@code source} below its configured level. */
    public LogCapture(Class<?> source, Level level) {
        this(source.getName());
        logger.setLevel(level);
    }

    public LogCapture(String loggerName) {
        logger = (Logger) LoggerFactory.getLogger(loggerName);
        previousLevel = logger.getLevel();
        appender.start();
        logger.addAppender(appender);
    }

    /** The fields of each record whose {@code event.name} is {@code name}, in their order. */
    public List<Map<String, String>> events(String name) {
        return List.copyOf(appender.list).stream()
                .filter(event -> event.getKeyValuePairs() != null)
                .map(event -> event.getKeyValuePairs().stream()
                        .collect(Collectors.toMap(pair -> pair.key, pair -> String.valueOf(pair.value))))
                .filter(fields -> name.equals(fields.get("event.name")))
                .toList();
    }

    /** The messages of the records at {@code level} or above, in their order. */
    public List<String> messagesAtLeast(Level level) {
        return List.copyOf(appender.list).stream()
                .filter(event -> event.getLevel().isGreaterOrEqual(level))
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    /** The records as the shipped configuration writes them, in their order. */
    public List<String> encoded() {
        return List.copyOf(appender.list).stream()
                .map(ShippedLogEncoder::encode)
                .toList();
    }

    @Override
    public void close() {
        logger.setLevel(previousLevel);
        logger.detachAppender(appender);
        appender.stop();
    }
}
