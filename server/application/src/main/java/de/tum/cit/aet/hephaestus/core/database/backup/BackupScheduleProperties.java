package de.tum.cit.aet.hephaestus.core.database.backup;

import jakarta.validation.constraints.Pattern;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * The backup of the database: whether one exists, and the backup schedules of the bundled PostgreSQL, which the server
 * reads to report how old the newest backup is. The
 * properties bind on every start, also without backups, so both may be empty here. The server reads the schedules only
 * when the names are set, and KubernetesBackupScheduleConfiguration then refuses an empty list or a blank namespace.
 *
 * @param namespace The namespace of the backup CronJobs. The chart sets it to the release namespace with backups on.
 * @param cronJobs Names of the backup CronJobs, comma-separated. The chart sets them with backups on; unset, the server
 *     reads no schedule and reports no backup age.
 * @param coverage Who backs up the database. The chart sets it from postgresql.bundled, postgresql.backup.enabled and
 *     postgresql.backup.externallyManaged. Unset, as in local development and tests, it is EXTERNAL: only the chart
 *     knows that the bundled PostgreSQL has no backup, so only the chart reports NONE.
 */
@Validated
@ConfigurationProperties(prefix = "hephaestus.database.backup", ignoreUnknownFields = false)
public record BackupScheduleProperties(
        @DefaultValue("") @Pattern(regexp = "|[a-z0-9](?:[-a-z0-9]{0,61}[a-z0-9])?")
        String namespace,

        @DefaultValue({}) List<@Pattern(regexp = "[a-z0-9](?:[-a-z0-9]{0,250}[a-z0-9])?") String> cronJobs,

        @DefaultValue("EXTERNAL") Coverage coverage) {

    /** Who backs up the database. */
    public enum Coverage {
        /** The chart's scheduled pgBackRest backups of the bundled PostgreSQL. */
        SCHEDULED,
        /** The operator backs up the database another way, or the database is not the bundled one. */
        EXTERNAL,
        /** The bundled PostgreSQL, with no backup. */
        NONE
    }
}
