package de.tum.cit.aet.hephaestus.operations.conversation.support;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** #5275: an ended support share leaves the database 90 days after it ends; a newer or active one stays. */
class SupportShareRetentionSweeperIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private SupportShareRetentionSweeper sweeper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MeterRegistry meters;

    @Test
    void shouldDeleteASharePastItsRetentionAndKeepNewerAndActiveOnes() {
        long workspace = Objects.requireNonNull(createWorkspace(
                        "share-retention", "Retention", "share-retention", AccountType.ORG, persistUser("sr-owner"))
                .getId());
        long person = Objects.requireNonNull(persistAccount("Sharing person").getId());
        long admin = Objects.requireNonNull(persistInstanceAdmin("Reader").getId());
        Instant now = Instant.now();
        UUID expiredLongAgo = share(workspace, person, admin, now.minus(Duration.ofDays(98)), null);
        UUID revokedLongAgo =
                share(workspace, person, admin, now.minus(Duration.ofDays(92)), now.minus(Duration.ofDays(91)));
        UUID expiredRecently = share(workspace, person, admin, now.minus(Duration.ofDays(96)), null);
        UUID active = share(workspace, person, admin, now.minus(Duration.ofDays(1)), null);
        double runs = successfulRuns();
        ScheduledLocks.free(jdbc, SupportShareRetentionSweeper.class, "sweep");

        sweeper.sweep();

        assertThat(remaining(List.of(expiredLongAgo, revokedLongAgo, expiredRecently, active)))
                .as("a share that ended 91 days ago goes; one that ended 89 days ago and an active one stay")
                .containsExactlyInAnyOrder(expiredRecently, active);
        assertThat(successfulRuns()).isEqualTo(runs + 1);
    }

    /** A share created at {@code createdAt}, which expires 7 days later unless {@code revokedAt} ends it earlier. */
    private UUID share(long workspace, long sharer, long reader, Instant createdAt, @Nullable Instant revokedAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO support_share(id,account_id,recipient_account_id,workspace_id,turn_id,created_at,"
                        + "expires_at,revoked_at) VALUES (?,?,?,?,?,?,?,?)",
                id,
                sharer,
                reader,
                workspace,
                UUID.randomUUID(),
                Timestamp.from(createdAt),
                Timestamp.from(createdAt.plus(Duration.ofDays(7))),
                revokedAt == null ? null : Timestamp.from(revokedAt));
        return id;
    }

    private List<UUID> remaining(List<UUID> ids) {
        return ids.stream()
                .filter(id -> Objects.equals(
                        jdbc.queryForObject("SELECT count(*) FROM support_share WHERE id=?", Long.class, id), 1L))
                .toList();
    }

    private double successfulRuns() {
        return meters.get("privacy.job.completed")
                .tag("job", "support_share_retention")
                .tag("outcome", "success")
                .counter()
                .count();
    }
}
