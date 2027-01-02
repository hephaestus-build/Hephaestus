package de.tum.cit.aet.hephaestus.platform.telemetry.metrics;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.InstallationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import java.time.Clock;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Gauges that show stored rows. Every server runs each query every 30 seconds. A failed read keeps the last values,
 * because it must not end an alert or restart its wait. The time of the last good read then shows that they are old.
 * Before the first good read a gauge is NaN, because 0 says that nothing waits.
 */
@Component
@ConditionalOnServerRole
public class StoredGauges {

    private static final Logger log = LoggerFactory.getLogger(StoredGauges.class);

    private final MeterRegistry meters;
    private final Clock clock;
    private final OrganizationJobs organizations;
    private final List<Read<?>> reads = new CopyOnWriteArrayList<>();

    public StoredGauges(MeterRegistry meters, Clock clock, OrganizationJobs organizations) {
        this.meters = meters;
        this.clock = clock;
        this.organizations = organizations;
    }

    /** Adds a query. {@code metric} names it in the time of its last good read: the first gauge that it feeds. */
    public <T> Read<T> read(String metric, Supplier<T> query) {
        var read = new Read<>(metric.replace('.', '_'), query);
        reads.add(read);
        return read;
    }

    /** Publish only after every organization has answered. A partial count can end an alert. */
    public <T> Read<List<T>> rows(String metric, Supplier<List<T>> query) {
        return read(
                metric,
                () -> organizations.active().stream()
                        .map(organization -> organization.bind().call(query::get))
                        .flatMap(Collection::stream)
                        .toList());
    }

    public Read<Long> oldest(String metric, Supplier<Long> seconds) {
        return read(
                metric,
                () -> organizations.active().stream()
                        .mapToLong(organization -> organization.bind().call(seconds::get))
                        .max()
                        .orElse(0));
    }

    @InstallationJob("Only the aggregate is installation-wide. Each query binds its own organization or inbox.")
    @Scheduled(fixedDelay = 30, initialDelay = 10, timeUnit = TimeUnit.SECONDS)
    @WorkspaceAgnostic("The gauges count over all workspaces and name none")
    public void sample() {
        reads.forEach(Read::run);
    }

    /** One query and the gauges that show its latest result. */
    public final class Read<T> {
        private final String gauge;
        private final Supplier<T> query;
        private volatile @Nullable T latest;

        /** The start of this server until the first good read, so a server that never reads gets old too. */
        private volatile long readAt = clock.instant().getEpochSecond();

        private Read(String gauge, Supplier<T> query) {
            this.gauge = gauge;
            this.query = query;
            Gauge.builder(CoreMetrics.INTEGRATION_GAUGE_READ_TIMESTAMP, () -> readAt)
                    .description("Unix time when this server last read the stored rows behind the gauge")
                    .tag("gauge", gauge)
                    .baseUnit("seconds")
                    .register(meters);
        }

        public void gauge(String name, String description, Tags tags, ToDoubleFunction<T> value) {
            Gauge.builder(name, () -> {
                        T result = latest;
                        return result == null ? Double.NaN : value.applyAsDouble(result);
                    })
                    .description(description)
                    .tags(tags)
                    .register(meters);
        }

        private void run() {
            try {
                latest = query.get();
                readAt = clock.instant().getEpochSecond();
            } catch (RuntimeException e) {
                log.atWarn()
                        .addKeyValue("event.name", "integration.gauge.read_failed")
                        .addKeyValue("gauge", gauge)
                        .addKeyValue("error.type", e.getClass().getName())
                        .log("A gauge could not read its stored rows and keeps its last values");
            }
        }
    }
}
