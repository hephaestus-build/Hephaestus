package de.tum.cit.aet.hephaestus.testconfig;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.LoggerFactory;

/** The structured events that one class logs while a piece of work runs, also on other threads. */
public final class LoggedEvents {

    private LoggedEvents() {}

    /** Runs {@code work} and returns the key-value pairs of each event of {@code source} whose event.name matches. */
    public static List<Map<String, Object>> during(Class<?> source, String eventName, ThrowingRunnable work)
            throws Exception {
        var logger = (Logger) LoggerFactory.getLogger(source);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            work.run();
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
        return appender.list.stream()
                .map(LoggedEvents::pairs)
                .filter(pairs -> eventName.equals(pairs.get("event.name")))
                .toList();
    }

    private static Map<String, Object> pairs(ILoggingEvent event) {
        var pairs = new HashMap<String, Object>();
        if (event.getKeyValuePairs() != null) for (var pair : event.getKeyValuePairs()) pairs.put(pair.key, pair.value);
        return pairs;
    }

    /** Work that may throw a checked exception. */
    public interface ThrowingRunnable {
        void run() throws Exception;
    }
}
