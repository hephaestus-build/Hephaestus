package de.tum.cit.aet.hephaestus.platform.jobs;

import de.tum.cit.aet.hephaestus.platform.persistence.events.EventPublicationStore;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.InstallationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MultiGauge;
import io.micrometer.core.instrument.Tags;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Counts, by listener, the event publications still open {@link #OVERDUE_AFTER} after they were published, and those
 * that are exhausted: {@link PublicationRedeliveryJob} retries a failed publication up to its attempt limit, and an
 * exhausted one is otherwise invisible. Every replica measures, so the gauges do not depend on which replica holds the
 * redelivery lock.
 */
@Component
@ConditionalOnServerRole
@Profile("!specs & !cds-training")
@WorkspaceAgnostic("Counts the instance-wide publication registry by listener; reads no workspace data")
public class OverduePublicationMeter {
    /** Event publications still open an hour after they were published, by listener. */
    static final String EVENT_PUBLICATIONS_OVERDUE = "event.publications.overdue";

    /** Event publications that failed every attempt and are retried no more, by listener. */
    static final String EVENT_PUBLICATIONS_EXHAUSTED = "event.publications.exhausted";

    private static final Logger log = LoggerFactory.getLogger(OverduePublicationMeter.class);

    static final Duration OVERDUE_AFTER = Duration.ofHours(1);

    private final EventPublicationStore publications;
    private final MultiGauge overdue;
    private final MultiGauge exhausted;

    public OverduePublicationMeter(EventPublicationStore publications, MeterRegistry meterRegistry) {
        this.publications = publications;
        this.overdue = MultiGauge.builder(OverduePublicationMeter.EVENT_PUBLICATIONS_OVERDUE)
                .description("Event publications still not completed one hour after they were published, by listener")
                .register(meterRegistry);
        this.exhausted = MultiGauge.builder(OverduePublicationMeter.EVENT_PUBLICATIONS_EXHAUSTED)
                .description("Event publications that failed every attempt and are retried no more, by listener")
                .register(meterRegistry);
    }

    @InstallationJob("This counts queue entries by listener without reading event bodies.")
    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT1M")
    public void measure() {
        Map<String, Long> overdueByListener = new TreeMap<>();
        Map<String, Long> exhaustedByListener = new TreeMap<>();
        try {
            for (var open : publications.openByListener(PublicationRedeliveryJob.MAX_ATTEMPTS, OVERDUE_AFTER)) {
                String listener = listenerName(open.listenerId());
                add(exhaustedByListener, listener, open.exhausted());
                add(overdueByListener, listener, open.overdue());
            }
        } catch (RuntimeException e) {
            // Keep the last counts: a database blip must not read as "nothing is overdue".
            log.warn(
                    "Overdue event publication count failed, keeping last values: errorType={}",
                    e.getClass().getName());
            return;
        }
        overdue.register(rows(overdueByListener), true);
        exhausted.register(rows(exhaustedByListener), true);
    }

    private static void add(Map<String, Long> byListener, String listener, long rows) {
        if (rows > 0) byListener.merge(listener, rows, Long::sum);
    }

    private static List<MultiGauge.Row<?>> rows(Map<String, Long> byListener) {
        return byListener.entrySet().stream()
                .<MultiGauge.Row<?>>map(
                        entry -> MultiGauge.Row.of(Tags.of("listener", entry.getKey()), entry.getValue()))
                .toList();
    }

    /** {@code Type.method}: the listener id is the method's full signature, too long for a label. */
    static String listenerName(String listenerId) {
        int parameters = listenerId.indexOf('(');
        String method = parameters < 0 ? listenerId : listenerId.substring(0, parameters);
        int methodDot = method.lastIndexOf('.');
        int typeDot = methodDot < 0 ? -1 : method.lastIndexOf('.', methodDot - 1);
        return method.substring(typeDot + 1);
    }
}
