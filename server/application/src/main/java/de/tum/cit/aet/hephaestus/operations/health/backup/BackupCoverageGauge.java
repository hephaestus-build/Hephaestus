package de.tum.cit.aet.hephaestus.operations.health.backup;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.CoreMetrics;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * Whether the database has a backup, as the gauge {@code database.backup.configured}: 0 while the bundled PostgreSQL
 * has no backup, else 1. Every server registers it at start, so the alert on it never waits for a first event, and a
 * database without a backup never reads as a missing series.
 */
@ConditionalOnServerRole
@Component
public class BackupCoverageGauge {

    public BackupCoverageGauge(BackupScheduleProperties properties, MeterRegistry meters) {
        int configured = properties.coverage() == BackupScheduleProperties.Coverage.NONE ? 0 : 1;
        Gauge.builder(CoreMetrics.DATABASE_BACKUP_CONFIGURED, () -> configured)
                .description("1 when the database has a backup: the chart's scheduled backup, or one that the operator"
                        + " manages; 0 when the bundled PostgreSQL has no backup")
                .register(meters);
    }
}
