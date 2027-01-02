package de.tum.cit.aet.hephaestus.operations.health.backup;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.platform.tenancy.InstallationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * How old the newest backup of each schedule of the bundled PostgreSQL is, as the gauge {@code database.backup.age}
 * with the tag {@code cronjob}, from one read of the backup schedules every five minutes.
 *
 * <p>Each schedule counts on its own, so a full backup that always fails does not hide behind differential backups that
 * succeed. Before its first success, a schedule counts from its creation, so a first backup that never runs also grows
 * old. A backup Job that waits Pending never succeeds, so its age grows too.
 *
 * <p>Fail-safe: the age of a schedule is infinite before the first read, after a read that failed, and while the
 * schedule is missing. It never keeps an older value or reports a default as a fresh backup.
 */
@ConditionalOnServerRole
@ConditionalOnProperty(prefix = "hephaestus.database.backup", name = "cron-jobs")
@Profile("!specs & !cds-training")
@Component
@WorkspaceAgnostic("The database backups belong to the instance, not to a workspace")
public class BackupScheduleMonitor {

    private static final Logger log = LoggerFactory.getLogger(BackupScheduleMonitor.class);

    private final BackupSchedules schedules;
    private final List<Watched> watched;
    private final Counter failures;

    public BackupScheduleMonitor(
            BackupSchedules schedules, BackupScheduleProperties properties, Clock clock, MeterRegistry meters) {
        this.schedules = schedules;
        this.watched = properties.cronJobs().stream().map(Watched::new).toList();
        for (var one : watched) {
            Gauge.builder(CoreMetrics.DATABASE_BACKUP_AGE, one, schedule -> schedule.ageSeconds(clock))
                    .description("Seconds since the newest successful backup of the schedule, or since its creation"
                            + " before the first; infinite before the first read, after a failed read and while the"
                            + " schedule is missing")
                    .baseUnit("seconds")
                    .tag("cronjob", one.name)
                    .register(meters);
        }
        this.failures = Counter.builder(CoreMetrics.DATABASE_BACKUP_SAMPLE_FAILURES)
                .description("Reads of a backup schedule that failed or found it missing")
                .register(meters);
    }

    @InstallationJob("The backup covers the database.")
    @Scheduled(fixedDelay = 5, initialDelay = 0, timeUnit = TimeUnit.MINUTES)
    public void sample() {
        watched.forEach(this::sample);
    }

    private void sample(Watched one) {
        String name = one.name;
        try {
            var schedule = schedules.read(name);
            if (schedule.isPresent()) {
                var success = schedule.get().lastSuccess();
                one.since = success != null ? success : schedule.get().created();
                return;
            }
            log.warn("Backup schedule missing, reporting an infinite age: schedule={}", name);
        } catch (RuntimeException e) {
            log.warn(
                    "Backup schedule read failed, reporting an infinite age: schedule={}, errorType={}",
                    name,
                    e.getClass().getName());
        }
        one.since = null;
        failures.increment();
    }

    /** One schedule of the configuration, and the moment from which its age counts. */
    private static final class Watched {

        private final String name;
        private volatile @Nullable Instant since;

        Watched(String name) {
            this.name = name;
        }

        double ageSeconds(Clock clock) {
            Instant anchor = since;
            return anchor == null
                    ? Double.POSITIVE_INFINITY
                    : Math.max(0, Duration.between(anchor, clock.instant()).toMillis() / 1000.0);
        }
    }
}
