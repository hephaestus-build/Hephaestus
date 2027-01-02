package de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry;

import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringFieldClass.Sink;
import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.slf4j.spi.LoggingEventBuilder;

/**
 * The one logger of the mentoring modules. A record has an event from a closed list ({@link MentoringLogEvent}) and
 * fields of the allowed classes only ({@link MentoringLogField}). A failure is recorded by its class, never by its
 * message or stack trace. Only validated correlation fields from the caller stay in the record.
 */
public final class MentoringLog {

    private final Logger log;

    private MentoringLog(Logger log) {
        this.log = log;
    }

    public static MentoringLog of(Class<?> owner) {
        return new MentoringLog(LoggerFactory.getLogger(owner));
    }

    public void debug(MentoringLogEvent event, MentoringLogField... fields) {
        write(log.atDebug(), event.eventName(), event.message(), fields);
    }

    public void debug(MentoringLogEvent event, Throwable failure, MentoringLogField... fields) {
        failure(log.atDebug(), event, failure, fields);
    }

    public void info(MentoringLogEvent event, MentoringLogField... fields) {
        write(log.atInfo(), event.eventName(), event.message(), fields);
    }

    public void info(MentoringLogEvent event, Throwable failure, MentoringLogField... fields) {
        failure(log.atInfo(), event, failure, fields);
    }

    public void warn(MentoringLogEvent event, MentoringLogField... fields) {
        write(log.atWarn(), event.eventName(), event.message(), fields);
    }

    /** A retryable failure carries only its class, as for an error. */
    public void warn(MentoringLogEvent event, Throwable failure, MentoringLogField... fields) {
        failure(log.atWarn(), event, failure, fields);
    }

    /** A failure: its class is the field {@code error.type}, and neither its message nor its trace is recorded. */
    public void error(MentoringLogEvent event, Throwable failure, MentoringLogField... fields) {
        failure(log.atError(), event, failure, fields);
    }

    /** Runs one step of a scheduled pass. If it fails, this records the failure, and the pass goes on. */
    public void attempt(long workspaceId, Runnable step) {
        try {
            step.run();
        } catch (RuntimeException failure) {
            error(
                    MentoringLogEvent.OPERATION_FAILED,
                    failure,
                    MentoringLogField.of(MentoringLogKey.WORKSPACE_ID, workspaceId));
        }
    }

    private static void failure(
            LoggingEventBuilder record, MentoringLogEvent event, Throwable failure, MentoringLogField[] fields) {
        write(
                record.addKeyValue("error.type", failure.getClass().getName()),
                event.eventName(),
                event.message(),
                fields);
    }

    private static void write(
            LoggingEventBuilder record, String eventName, String message, MentoringLogField... fields) {
        LoggingEventBuilder event = record.addKeyValue("event.name", eventName);
        for (MentoringLogField field : fields) {
            event = event.addKeyValue(field.key(), field.valueFor(Sink.LOG));
        }
        var previous = MDC.getCopyOfContextMap();
        try {
            MDC.setContextMap(logContext(previous));
            event.log(message);
        } finally {
            if (previous == null) MDC.clear();
            else MDC.setContextMap(previous);
        }
    }

    private static Map<String, String> logContext(@Nullable Map<String, String> previous) {
        if (previous == null || previous.isEmpty()) return Map.of();

        var retained = new HashMap<String, String>();
        for (MentoringLogKey key : MentoringLogKey.values()) {
            var value = previous.get(key.key());
            if (value != null && key.acceptsContextValue(value)) retained.put(key.key(), value);
        }
        return retained;
    }
}
