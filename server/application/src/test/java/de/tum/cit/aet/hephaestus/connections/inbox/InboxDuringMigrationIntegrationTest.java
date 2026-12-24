package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore.Claimed;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

/** The inbox gives no new lease while a migration runs, and keeps the leases from before it. */
@Isolated("a running migration stops the inbox of every workspace")
class InboxDuringMigrationIntegrationTest extends BaseIntegrationTest {

    private static final Duration LEASE = Duration.ofMinutes(5);

    @Autowired
    private ApplicationContext context;

    @Autowired
    private ProviderEventHandlerResolver resolver;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    private OwnInbox inbox;
    private ProviderEventStore store;
    private long event;

    @BeforeEach
    void storeAnEvent() {
        long workspace = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.name("inbox-migration")))
                .getId());
        inbox = new OwnInbox(context);
        inbox.ownWorkspace(workspace);
        store = inbox.store();
        event = StoredEventHandling.stored(store, jdbc, workspace, "github.acme.repo.issues");
    }

    @AfterEach
    void closeInbox() {
        inbox.close();
    }

    private Optional<Long> claim() {
        return StoredEventHandling.claim(store, resolver, LEASE).map(Claimed::id);
    }

    @Test
    void shouldClaimNoEventWhileAMigrationRunsAndClaimItOnceTheMigrationEnds() throws Exception {
        try (var _ = RunningMigration.start(dataSource)) {
            assertThat(claim()).isEmpty();
        }

        assertThat(claim()).contains(event);
    }

    @Test
    void shouldRefuseANewEventLeaseOfAnyStatementShapeWhileAMigrationRuns() throws Exception {
        try (var _ = RunningMigration.start(dataSource)) {
            assertThatThrownBy(() -> jdbc.update("""
                            UPDATE provider_event e SET state = 'LEASED', attempt = e.attempt + 1,
                                lease_epoch = (e.lease_epoch + 1), leased_until = clock_timestamp() + interval '1 minute'
                            WHERE e.id = ?
                            """, event)).hasMessageContaining("takes no new lease");
            // A lease at the same epoch is still a new lease.
            assertThatThrownBy(() -> jdbc.update("""
                            UPDATE provider_event SET state = 'LEASED', leased_until = clock_timestamp() + interval '1 minute'
                            WHERE id = ? AND state = 'QUEUED'
                            """, event)).hasMessageContaining("takes no new lease");
            assertThat(jdbc.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, event))
                    .isEqualTo("QUEUED");
        }
        assertThat(claim()).contains(event);
    }

    @Test
    void shouldLetAnEventClaimedBeforeAMigrationRenewAndCompleteWhileTheMigrationRuns() throws Exception {
        Claimed claimed = StoredEventHandling.claim(store, resolver, LEASE).orElseThrow();

        try (var _ = RunningMigration.start(dataSource)) {
            assertThat(store.renew(claimed.id(), claimed.leaseEpoch(), LEASE)).isTrue();
            assertThat(store.complete(claimed.id(), claimed.leaseEpoch())).isTrue();
        }
    }
}
