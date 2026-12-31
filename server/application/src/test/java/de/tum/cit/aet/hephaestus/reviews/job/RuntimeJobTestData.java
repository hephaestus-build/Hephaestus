package de.tum.cit.aet.hephaestus.reviews.job;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The review jobs and their runs of an earlier release, for the tests of migrations over a schema that has them. */
public final class RuntimeJobTestData {
    private RuntimeJobTestData() {}

    /**
     * Inserts the run that a job in {@code jobStatus} needs, and returns its id for the job's {@code run_id}.
     *
     * @param jobStatus RUNNING or COMPLETED
     * @param attempt the number of the attempt that holds or held the job
     */
    public static UUID insertRun(JdbcTemplate jdbc, long workspaceId, UUID reviewId, String jobStatus, int attempt) {
        UUID runId = UUID.randomUUID();
        boolean running = jobStatus.equals("RUNNING");
        jdbc.update(
                """
                INSERT INTO agent_run(id, workspace_id, kind, band, concurrency_key, state, attempt, lease_epoch,
                    leased_until, available_at, stop_reason, created_at, started_at, ended_at)
                VALUES (?, ?, 'REVIEW', 'BATCH', ?, ?, 0, ?,
                    CASE WHEN ? THEN clock_timestamp() + interval '10 minutes' END, clock_timestamp(),
                    CASE WHEN ? THEN NULL ELSE 'COMPLETED' END, clock_timestamp(), clock_timestamp(),
                    CASE WHEN ? THEN NULL ELSE clock_timestamp() END)
                """,
                runId,
                workspaceId,
                "review:" + reviewId + ":" + runId,
                running ? "LEASED" : "ENDED",
                attempt + 1,
                running,
                running,
                running);
        return runId;
    }

    /**
     * Runs an {@code UPDATE review_job} and ends the run of each job that it completed. Both share one transaction,
     * because the database checks at the commit that a job and its run agree.
     *
     * @return the jobs the update changed
     */
    public static List<UUID> updateJobs(JdbcTemplate jdbc, String update, Object... args) {
        var transactions =
                new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
        return Objects.requireNonNull(transactions.execute(status -> {
            List<UUID> changed = jdbc.query(update + " RETURNING id", (rs, row) -> rs.getObject(1, UUID.class), args);
            for (UUID job : changed) jdbc.update("""
                        UPDATE agent_run r SET state = 'ENDED', leased_until = NULL, hold_reason = NULL,
                            stop_reason = 'COMPLETED', ended_at = clock_timestamp()
                        FROM review_job j
                        WHERE j.id = ? AND r.id = j.run_id AND j.status = 'COMPLETED' AND r.state <> 'ENDED'
                        """, job);
            return changed;
        }));
    }
}
