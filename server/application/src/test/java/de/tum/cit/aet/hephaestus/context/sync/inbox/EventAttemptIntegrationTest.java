package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

class EventAttemptIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final Instant NOW = Instant.parse("2026-11-06T12:00:00Z");

    @Autowired
    private WorkspaceRepository inboxWorkspaces;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ProviderEventDispatch inbox;

    @Autowired
    private ProviderEventStore store;

    @Autowired
    private ConsumerInboxPurge purge;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private ProviderEventErrorHandler failures;

    private Workspace workspace;
    private Workspace other;

    @BeforeEach
    void setUp() {
        String unique = UUID.randomUUID().toString();
        var owner = persistUser("admin");
        workspace = createWorkspace("inbox-a-" + unique, "A", "inbox-a", AccountType.ORG, owner);
        other = createWorkspace("inbox-b-" + unique, "B", "inbox-b", AccountType.ORG, owner);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "tools.jackson.core.exc.StreamReadException",
                "tools.jackson.databind.exc.MismatchedInputException",
                "payload text that must not appear in the inbox"
            })
    void shouldStoreOnlyASafeClassNameForAnUnreadablePayload(String failure) {
        long id = event(workspace.getId());
        var event = ProviderEvents.event("github.inbox-a.repo.issues", "{}");
        var claimed = new ProviderEventStore.Claimed(id, workspace.getId(), event, 1, 0, 1, null);

        failures.handleFailure(claimed, PayloadParsingException.reported(failure));

        String expected = failure.contains(" ") ? PayloadParsingException.class.getName() : failure;
        assertThat(jdbc.queryForObject("SELECT error_class FROM provider_event WHERE id = ?", String.class, id))
                .isEqualTo(expected);
    }

    @Test
    void shouldKeepCommittedItemsAndRetryOnlyTheRolledBackItemAfterPartialFailure() {
        long event = event(workspace.getId());
        assertThatThrownBy(() -> StoredEventHandling.dispatch(inbox, event, 1, NOW, attempt -> {
                    append(attempt, workspace, "item.41", "1");
                    transactions.executeWithoutResult(status -> {
                        append(attempt, workspace, "item.82", "2");
                        throw new IllegalStateException("Lost the second step before commit");
                    });
                }))
                .isInstanceOf(IllegalStateException.class);
        assertThat(name(workspace)).isEqualTo("A1");
        assertThat(store.hasStep(event, "item.41")).isTrue();
        assertThat(store.hasStep(event, "item.82")).isFalse();

        // Enumeration order can change: the stable item identity, rather than its position, is the key.
        StoredEventHandling.dispatch(inbox, event, 1, NOW, attempt -> {
            append(attempt, workspace, "item.82", "2");
            append(attempt, workspace, "item.41", "1");
        });
        assertThat(name(workspace)).isEqualTo("A12");
    }

    @Test
    void shouldClaimOnTheActualWorkerThreadAndCommitOnlyOneConcurrentEffect() throws Exception {
        long event = event(workspace.getId());
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            Runnable work = () -> {
                ready.countDown();
                await(start);
                StoredEventHandling.dispatch(
                        inbox, event, 1, NOW, attempt -> append(attempt, workspace, "persist", "!"));
            };
            var first = workers.submit(OrganizationJobs.capture(work));
            var second = workers.submit(OrganizationJobs.capture(work));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            first.get(20, TimeUnit.SECONDS);
            second.get(20, TimeUnit.SECONDS);
        }
        assertThat(name(workspace)).isEqualTo("A!");
    }

    @Test
    void shouldKeepTheStepsOfEachEventApart() {
        long first = event(workspace.getId());
        long second = event(workspace.getId());
        StoredEventHandling.dispatch(inbox, first, 1, NOW, attempt -> append(attempt, workspace, "persist", "!"));
        StoredEventHandling.dispatch(inbox, second, 1, NOW, attempt -> append(attempt, workspace, "persist", "?"));
        assertThat(name(workspace)).isEqualTo("A!?");
    }

    @Test
    void shouldEraseOnlyThePurgedWorkspacesEventsAndKeepInstallationEvents() {
        long purged = event(workspace.getId());
        long kept = event(other.getId());
        long installation = event(null);
        StoredEventHandling.dispatch(inbox, purged, 1, NOW, attempt -> append(attempt, workspace, "persist", "!"));

        purge.deleteWorkspaceData(workspace.getId());

        assertThat(exists(purged)).isFalse();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_event_step WHERE event_id = ?", Long.class, purged))
                .isZero();
        assertThat(exists(kept)).isTrue();
        assertThat(exists(installation)).isTrue();
    }

    @Test
    void shouldNotRepeatTheWritesOfAnEventThatAnEarlierVersionHandledInPart() {
        long event = event(workspace.getId());
        // The step as version 1.0.0-rc.31 stores it after the writes of an issue event.
        jdbc.update(
                "INSERT INTO provider_event_step (event_id, step_name, processed_at) VALUES (?, 'handler.GITHUB.repository.issues', now())",
                event);
        var writes = new AtomicInteger();

        handle(event, attempt -> once(attempt, writes::incrementAndGet));

        assertThat(writes).hasValue(0);
    }

    @Test
    void shouldWriteOnceWhenAnEventFailsAfterItsWritesAndRunsAgain() {
        long event = event(workspace.getId());
        assertThatThrownBy(() -> handle(event, attempt -> {
                    once(attempt, () -> rename(workspace, "1"));
                    throw new IllegalStateException("The provider did not answer");
                }))
                .isInstanceOf(IllegalStateException.class);
        assertThat(name(workspace)).isEqualTo("A1");

        handle(event, attempt -> {
            once(attempt, () -> rename(workspace, "2"));
            append(attempt, workspace, "after.the.answer", "3");
        });
        assertThat(name(workspace)).isEqualTo("A13");
    }

    @Test
    void shouldRunTheWritesAgainWhenTheirTransactionRolledBack() {
        long event = event(workspace.getId());
        assertThatThrownBy(() -> handle(
                        event,
                        attempt -> once(attempt, () -> {
                            rename(workspace, "1");
                            throw new IllegalStateException("The write failed");
                        })))
                .isInstanceOf(IllegalStateException.class);
        assertThat(name(workspace)).isEqualTo("A");

        handle(event, attempt -> once(attempt, () -> rename(workspace, "2")));
        assertThat(name(workspace)).isEqualTo("A2");
    }

    @Test
    void shouldHoldATransactionOnlyWhileTheHandlerWrites() {
        var active = new ArrayList<Boolean>();
        handle(event(workspace.getId()), attempt -> {
            active.add(TransactionSynchronizationManager.isActualTransactionActive());
            once(attempt, () -> active.add(TransactionSynchronizationManager.isActualTransactionActive()));
            active.add(TransactionSynchronizationManager.isActualTransactionActive());
        });
        assertThat(active).containsExactly(false, true, false);
    }

    @Test
    void shouldRunEveryStepOfWorkThatNoEventStarted() {
        var attempt = EventSteps.untracked();
        assertThat(attempt.claim("ordinary-sync")).isTrue();
        assertThat(attempt.claim("ordinary-sync")).isTrue();
        assertThat(attempt.completed("ordinary-sync")).isFalse();
        assertThatThrownBy(() -> once(attempt, () -> {})).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldRefuseClaimsOutsideTheBusinessTransaction() {
        long event = event(workspace.getId());
        assertThatThrownBy(
                        () -> StoredEventHandling.dispatch(inbox, event, 1, NOW, attempt -> attempt.claim("persist")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(store.hasStep(event, "persist")).isFalse();
    }

    @Test
    void shouldRejectAnAttemptWhileAnotherEventIsHandledAndAfterItsOwn() {
        long outer = event(workspace.getId());
        long inner = event(workspace.getId());
        var saved = new ArrayList<EventSteps>();
        StoredEventHandling.dispatch(inbox, outer, 1, NOW, attempt -> {
            saved.add(attempt);
            StoredEventHandling.dispatch(inbox, inner, 1, NOW.plusSeconds(5), nested -> {
                assertThat(nested.eventReceipt()).isEqualTo(NOW.plusSeconds(5));
                assertThatThrownBy(() -> attempt.completed("step")).isInstanceOf(IllegalStateException.class);
            });
            assertThat(attempt.completed("step")).isFalse();
        });
        assertThatThrownBy(() -> saved.getFirst().completed("step")).isInstanceOf(IllegalStateException.class);
    }

    private void once(EventSteps steps, Runnable writes) {
        transactions.executeWithoutResult(status -> {
            if (steps.claimEvent()) writes.run();
        });
    }

    private void handle(long event, Consumer<EventSteps> work) {
        var stored = new ProviderEvent(
                "github.acme.repo.issues", ProviderEvents.details(), "{}".getBytes(StandardCharsets.UTF_8), NOW);
        var key = new EventTypeKey(IntegrationKind.GITHUB, "repository.issues");
        StoredEventHandling.dispatch(inbox, event, 1, stored, StoredEventHandling.handler(key, work));
    }

    private long event(@Nullable Long workspaceId) {
        String delivery = UUID.randomUUID().toString();
        store.store(List.of(new InboxArrivals.Arrival(
                workspaceId,
                IntegrationKind.GITHUB,
                "github.acme.repo-" + delivery + ".issues",
                delivery,
                false,
                ProviderEvents.details(),
                "{}".getBytes(StandardCharsets.UTF_8))));
        long id = Objects.requireNonNull(
                jdbc.queryForObject("SELECT id FROM provider_event WHERE delivery_key = ?", Long.class, delivery));
        jdbc.update(
                "UPDATE provider_event SET state='LEASED', lease_epoch=1, leased_until=clock_timestamp()+interval '5 minutes' WHERE id=?",
                id);
        return id;
    }

    private boolean exists(long event) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM provider_event WHERE id = ?)", Boolean.class, event));
    }

    private void append(EventSteps attempt, Workspace target, String step, String suffix) {
        transactions.executeWithoutResult(status -> {
            if (!attempt.claim(step)) return;
            rename(target, suffix);
        });
    }

    private void rename(Workspace target, String suffix) {
        Workspace current = inboxWorkspaces.findById(target.getId()).orElseThrow();
        current.setDisplayName(current.getDisplayName() + suffix);
        inboxWorkspaces.saveAndFlush(current);
    }

    private String name(Workspace target) {
        return Objects.requireNonNull(transactions.execute(
                status -> inboxWorkspaces.findById(target.getId()).orElseThrow().getDisplayName()));
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Worker did not start");
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(failure);
        }
    }
}
