package de.tum.cit.aet.hephaestus.context.entities.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventService;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventView;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.ReferencedEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.ScmMirrorErasedEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventChange;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventChange.Side;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput.Part;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventDispatch;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.context.sync.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.privacy.adapter.ReviewOccasionPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.runs.ItemEventState;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewOccasionRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewOccasions;
import de.tum.cit.aet.hephaestus.reviews.triggers.ReviewOccasionPass;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class ItemEventServiceIntegrationTest extends BaseIntegrationTest {
    private static final Instant AT = Instant.parse("2026-10-14T10:00:00Z");

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private ItemIndexService writer;

    @Autowired
    private ItemEventService service;

    @Autowired
    private ItemEventRepository events;

    @Autowired
    private ItemEventEvidenceErasure erasure;

    @Autowired
    private ItemEventRetention retention;

    @Autowired
    private WorkEvents stored;

    @Autowired
    private ReferencedEvents references;

    @Autowired
    private ReviewOccasionRepository occasions;

    @Autowired
    private ReviewOccasions decisions;

    @Autowired
    private ReviewOccasionPass pass;

    @Autowired
    private ProviderEventStore inbox;

    @Autowired
    private ProviderEventDispatch dispatch;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private ItemEventLedgerProperties properties;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ProviderUserRepository users;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private AccountIdentityQuery identities;

    @Test
    void shouldRetainABotProviderActorSeparatelyFromTheRequestingAccount() {
        var provider = providers.saveAndFlush(new IdentityProvider(
                IdentityProviderType.GITHUB, "https://events-" + UUID.randomUUID() + ".example.test"));
        var bot = TestUserFactory.createUser(731L, "event-bot", provider);
        bot.setType(ProviderUser.Type.BOT);
        bot = users.saveAndFlush(bot);
        var requester = accounts.saveAndFlush(new Account("Requester"));
        var input = input();
        var id = recordEvent(new ItemEventInput(
                input.workspaceId(),
                input.itemId(),
                input.name(),
                Objects.requireNonNull(input.itemVersion()),
                input.occurredAt(),
                FoundBy.SYNC,
                bot.getId(),
                requester.getId()));
        assertThat(recordEvent(new ItemEventInput(
                        input.workspaceId(),
                        input.itemId(),
                        input.name(),
                        Objects.requireNonNull(input.itemVersion()),
                        AT.plusSeconds(5),
                        FoundBy.WEBHOOK,
                        null,
                        null)))
                .isEqualTo(id);
        var recorded = event(input.workspaceId(), id);
        assertThat(recorded.getActorUserId()).isEqualTo(bot.getId());
        assertThat(recorded.getRequestedById()).isEqualTo(requester.getId());
        assertThat(identities.resolveAccountId(Objects.requireNonNull(provider.getId()), "731", null))
                .isEmpty();
    }

    @Test
    void shouldExportOnlyAttributedDecisionsAndForgetTheirLinksAcrossWorkspaces(
            @Autowired ReviewOccasionPersonDataCatalog catalog, @Autowired ItemEventPersonDataCatalog facts) {
        var provider = providers.saveAndFlush(new IdentityProvider(
                IdentityProviderType.GITHUB, "https://events-" + UUID.randomUUID() + ".example.test"));
        var actor = users.saveAndFlush(TestUserFactory.createUser(732L, "event-actor", provider));
        var requester = accounts.saveAndFlush(new Account("Requester"));
        var other = accounts.saveAndFlush(new Account("Other"));
        var first = input();
        var second = input();
        assertThat(first.workspaceId()).isNotEqualTo(second.workspaceId());
        var own = recordEvent(new ItemEventInput(
                first.workspaceId(),
                first.itemId(),
                first.name(),
                "v1",
                first.occurredAt(),
                FoundBy.WEBHOOK,
                actor.getId(),
                null));
        var asked = recordEvent(new ItemEventInput(
                second.workspaceId(),
                second.itemId(),
                second.name(),
                "v2",
                second.occurredAt(),
                FoundBy.WEBHOOK,
                null,
                requester.getId()));
        recordEvent(new ItemEventInput(
                second.workspaceId(),
                second.itemId(),
                second.name(),
                "unrelated",
                second.occurredAt(),
                FoundBy.WEBHOOK,
                null,
                other.getId()));
        var subject = new PersonScope(requester.getId(), List.of(), List.of(actor.getId()));
        var store = personDataSteps.of(catalog.contributors().getFirst());
        var selection = store.select(subject);
        var exported = transactions.execute(ignored -> {
            owners.ofJob(Objects.requireNonNull(requester.getId()));
            var rows = catalog.contributors().getFirst().export(selection, subject);
            // Ending a review in the same erasure transaction must preserve the account owner.
            decisions.pendingAt(second.workspaceId(), second.itemId(), "v2");
            assertThat(fixtureRows.queryForObject("SELECT public.current_owner_account()", Long.class))
                    .isEqualTo(requester.getId());
            return rows;
        });
        assertThat(exported)
                .satisfiesExactlyInAnyOrder(
                        row -> {
                            assertThat(row.path("id").asString()).isEqualTo(own.toString());
                            assertThat(row.has("reason")).isTrue();
                            assertThat(row.has("decided_at")).isTrue();
                            assertThat(row.has("retry_at")).isTrue();
                        },
                        row -> {
                            assertThat(row.path("id").asString()).isEqualTo(asked.toString());
                            assertThat(row.propertyNames()).containsExactlyInAnyOrder("id", "state");
                        });
        assertThat(store.erase(selection, subject)).isZero();
        for (var source : personDataSteps.of(facts)) {
            var keys = source.select(subject);
            if (source.store().equals("item_event_requester"))
                assertThat(((PersonDataCatalog.Store) source).export(keys, subject))
                        .singleElement()
                        .satisfies(row -> assertThat(row.has("stop_reason")).isFalse());
            source.erase(keys, subject);
        }
        assertThat(store.select(subject).rows()).isEmpty();
    }

    @Test
    void shouldFindTheSameProviderActorInBothWorkspacesWithoutAnAccountOrMembership(
            @Autowired ReviewOccasionPersonDataCatalog catalog) {
        var provider = providers.saveAndFlush(new IdentityProvider(
                IdentityProviderType.GITHUB, "https://events-" + UUID.randomUUID() + ".example.test"));
        var actor = users.saveAndFlush(TestUserFactory.createUser(733L, "event-actor", provider));
        var eventsByActor = Stream.of(input(), input())
                .map(work -> recordEvent(new ItemEventInput(
                        work.workspaceId(),
                        work.itemId(),
                        work.name(),
                        "v1",
                        work.occurredAt(),
                        FoundBy.SYNC,
                        actor.getId(),
                        null)))
                .map(UUID::toString)
                .toList();
        var store = personDataSteps.of(catalog.contributors().getFirst());
        var subject = new PersonScope(null, List.of(), List.of(actor.getId()));
        assertThat(store.select(subject).rows())
                .extracting(key -> key.columns().get("id"))
                .containsExactlyInAnyOrderElementsOf(eventsByActor);
    }

    @Test
    void shouldKeepTheDeliveryKeyThroughThePendingReviewDeadline() {
        var input = input();
        var id = recordEvent(input);
        var shortRetention = new ItemEventLedgerProperties(
                Duration.ofHours(1),
                Duration.ofDays(7),
                100,
                Duration.ofDays(1),
                Duration.ZERO,
                Duration.ofMinutes(10),
                Duration.ZERO,
                Duration.ofHours(1));
        var beforeDeadline =
                service.find(input.workspaceId(), id).orElseThrow().recordedAt().plus(Duration.ofDays(2));
        retention.deleteExpired(beforeDeadline.minus(shortRetention.historyFor()), 100);
        assertThat(recordEvent(input)).isEqualTo(id);
    }

    @Test
    void shouldKeepAnOldActThatWasJustImportedAndCountItsAgeFromTheImport() {
        var work = input();
        var acted = Instant.parse("2020-01-01T00:00:00Z");
        var id = recordEvent(new ItemEventInput(
                work.workspaceId(), work.itemId(), work.name(), "imported", acted, FoundBy.SYNC, null, null));
        var undated = recordEvent(new ItemEventInput(
                work.workspaceId(), work.itemId(), work.name(), "undated", null, FoundBy.SYNC, null, null));

        retention.retire(Instant.now());

        var event = event(work.workspaceId(), id);
        assertThat(event.getOccurredAt()).isEqualTo(acted);
        assertThat(event.getRecordedAt()).isCloseTo(Instant.now(), within(1, ChronoUnit.MINUTES));
        assertThat(event(work.workspaceId(), undated).getOccurredAt()).isNull();
        assertThat(WorkFixtures.inWorkspace(
                                work.workspaceId(), () -> stored.history(work.workspaceId(), work.itemId(), 0, 10))
                        .events())
                .extracting(WorkEvents.Recorded::id)
                .containsExactly(undated, id);
    }

    @Test
    void shouldPassAFullPageOfNamedEventsAndKeepTheCutoffAndDeletionLimit() throws Exception {
        var cutoff = Instant.parse("1860-01-01T00:00:00Z");
        var first = input();
        var second = input();
        var named = oldEvent(first, cutoff.minusSeconds(4));
        var alsoNamed = oldEvent(second, cutoff.minusSeconds(4));
        review(first, named);
        review(second, alsoNamed);
        var thirdNamed = oldEvent(first, cutoff.minusSeconds(3));
        review(first, thirdNamed);
        // The tied events straddle pages two and three in either UUID order. Only one deletion remains on page three.
        var unused = oldEvent(first, cutoff.minusSeconds(2));
        var other = oldEvent(second, cutoff.minusSeconds(2));
        var later = oldEvent(first, cutoff.minusSeconds(1));
        var boundary = oldEvent(second, cutoff);
        OrganizationJobs.workspace(first.workspaceId())
                .run(() -> transactions.executeWithoutResult(
                        status -> assertThat(references.referenced(first.workspaceId(), Set.of(named, alsoNamed)))
                                .containsExactly(named)));

        var sweep = HeldTransaction.holdIn(transactions, jdbc, () -> retention.deleteExpired(cutoff, 2));
        sweep.commitAfter(
                CompletableFuture.completedFuture(null),
                () -> OrganizationJobs.workspace(first.workspaceId())
                        .run(() -> assertThat(fixtureRows.queryForList(
                                        "SELECT id FROM item_event WHERE workspace_id=? AND id=? FOR UPDATE NOWAIT",
                                        UUID.class,
                                        first.workspaceId(),
                                        named))
                                .containsExactly(named)));

        assertThat(service.find(first.workspaceId(), named)).isPresent();
        assertThat(service.find(second.workspaceId(), alsoNamed)).isPresent();
        assertThat(service.find(first.workspaceId(), thirdNamed)).isPresent();
        assertThat(service.find(first.workspaceId(), unused)).isEmpty();
        assertThat(service.find(second.workspaceId(), other)).isEmpty();
        assertThat(service.find(first.workspaceId(), later)).isPresent();
        retention.deleteExpired(cutoff, 2);
        assertThat(service.find(first.workspaceId(), later)).isEmpty();
        assertThat(service.find(second.workspaceId(), boundary)).isPresent();
        // Nothing names it, so it would take the one deletion that a sweep of another test allows.
        OrganizationJobs.workspace(second.workspaceId())
                .run(() -> fixtureRows.update("DELETE FROM item_event WHERE id = ?", boundary));
    }

    @Test
    void shouldSkipAnEventWhileAReviewClaimsItAndRetireTheNextOne() throws Exception {
        var cutoff = Instant.parse("1890-01-01T00:00:00Z");
        var work = input();
        var claimed = oldEvent(work, cutoff.minusSeconds(2));
        var unused = oldEvent(work, cutoff.minusSeconds(1));
        var writerLock = HeldTransaction.holdIn(transactions, jdbc, () -> review(work, claimed));
        var sweep = CompletableFuture.runAsync(OrganizationJobs.capture(() -> retention.deleteExpired(cutoff, 1)));
        writerLock.commitAfter(sweep, () -> assertThat(sweep).isDone());
        sweep.get(10, TimeUnit.SECONDS);

        assertThat(service.find(work.workspaceId(), claimed)).isPresent();
        assertThat(service.find(work.workspaceId(), unused)).isEmpty();
    }

    @Test
    void shouldKeepAnEventWhenAReviewCommitsBetweenTheFirstCheckAndTheLock() {
        var cutoff = Instant.parse("1870-01-01T00:00:00Z");
        var work = input();
        var event = oldEvent(work, cutoff.minusSeconds(1));
        ReferencedEvents concurrent = (workspace, ids) -> {
            var named = references.referenced(workspace, ids);
            if (ids.contains(event) && !named.contains(event))
                CompletableFuture.runAsync(OrganizationJobs.capture(() -> review(work, event)))
                        .orTimeout(10, TimeUnit.SECONDS)
                        .join();
            return named;
        };
        new ItemEventRetention(events, concurrent, properties, transactions, owners).deleteExpired(cutoff, 1);
        assertThat(service.find(work.workspaceId(), event)).isPresent();
    }

    @Test
    void shouldMakeALateReviewWaitAndRefuseItsReferenceWhenTheEventIsGone() throws Exception {
        var cutoff = Instant.parse("1880-01-01T00:00:00Z");
        var work = input();
        var event = oldEvent(work, cutoff.minusSeconds(1));
        var deletion = HeldTransaction.holdIn(transactions, jdbc, () -> retention.deleteExpired(cutoff, 1));
        var late = CompletableFuture.runAsync(OrganizationJobs.capture(() -> review(work, event)));
        deletion.commitAfter(late, () -> assertThat(late).isNotDone());

        assertThatThrownBy(late::join)
                .hasCauseInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("sfk_review_event");
        assertThat(service.find(work.workspaceId(), event)).isEmpty();
    }

    private UUID oldEvent(ItemEventInput work, Instant recordedAt) {
        // Publishing these historical events would leave overdue occasions for the shared review pass.
        var id = UUID.randomUUID();
        OrganizationJobs.workspace(work.workspaceId())
                .run(() -> transactions.executeWithoutResult(status -> assertThat(events.insertIfAbsent(
                                id,
                                work.workspaceId(),
                                work.itemId(),
                                work.name().wire(),
                                UUID.randomUUID().toString(),
                                null,
                                null,
                                recordedAt,
                                work.foundBy().name(),
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                true))
                        .isOne()));
        assertThat(decisions.find(work.workspaceId(), id)).isEmpty();
        return id;
    }

    private UUID pendingEvent(
            ItemEventInput work, Instant recordedAt, ItemEventState state, @Nullable ReviewRequestReason reason) {
        UUID id = oldEvent(work, recordedAt);
        assertThat(decisions.record(new ItemEventRecorded(work.workspaceId(), id, work.itemId())))
                .isTrue();
        if (state != ItemEventState.RECORDED)
            assertThat(decisions.decide(work.workspaceId(), id, ItemEventState.RECORDED, state, reason))
                    .isTrue();
        return id;
    }

    private void review(ItemEventInput work, UUID event) {
        WorkFixtures.inWorkspace(
                work.workspaceId(),
                () -> fixtureRows.update("""
                INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,event_id,ordered_at,version_kind,audience)
                VALUES (?,?,?,'gitlab.work_item','ITEM','test-version','EVENT',?,now(),'ITEM_REVISION','PERSONAL')
                """, UUID.randomUUID(), work.workspaceId(), work.itemId(), event));
    }

    @Test
    void shouldPreserveFirstRecordedFactsOnRedelivery() {
        var input = input();
        UUID id = recordEvent(input);
        assertThat(recordEvent(new ItemEventInput(
                        input.workspaceId(),
                        input.itemId(),
                        input.name(),
                        Objects.requireNonNull(input.itemVersion()),
                        AT.plusSeconds(1),
                        FoundBy.SYNC,
                        null,
                        null)))
                .isEqualTo(id);
        var event = event(input.workspaceId(), id);
        assertThat(event.getOccurredAt()).isEqualTo(input.occurredAt());
        assertThat(event.getFoundBy()).isEqualTo(FoundBy.WEBHOOK);
    }

    @ParameterizedTest
    @CsvSource({"7, EXPIRED, PENDING_DEADLINE_EXCEEDED", "5, RECORDED,"})
    void shouldOfferNoReviewForAnOccasionWhoseDeliveryWaitedTooLong(
            int hours, ItemEventState state, @Nullable ReviewRequestReason reason) {
        var input = input();
        long delivery =
                StoredEventHandling.leased(inbox, fixtureRows, input.workspaceId(), "gitlab.?connection.7.note");
        OrganizationJobs.workspace(input.workspaceId())
                .run(() -> fixtureRows.update(
                        "UPDATE provider_event SET received_at = now() - make_interval(hours => ?) WHERE id = ?",
                        hours,
                        delivery));
        var receivedAt = Instant.now().minus(Duration.ofHours(hours));
        var recorded = new AtomicReference<UUID>();

        // After the commit, the review listener decides an occasion that is still open.
        Runnable handling = () -> transactions.executeWithoutResult(status -> {
            UUID id = recordEvent(input);
            recorded.set(id);
            var event = event(input.workspaceId(), id);
            assertThat(event.getStopReason()).isEqualTo(reason == null ? null : ItemEventView.Stop.ARRIVED_LATE);
            assertThat(event.getItemVersion()).isEqualTo(input.itemVersion());
            assertThat(decisions.find(input.workspaceId(), id)).isEmpty();
            assertThat(decisions.pendingAt(
                            input.workspaceId(), input.itemId(), Objects.requireNonNull(input.itemVersion())))
                    .isEqualTo(reason == null);
        });
        OrganizationJobs.workspace(input.workspaceId())
                .run(() -> StoredEventHandling.dispatch(dispatch, delivery, 1, receivedAt, attempt -> handling.run()));

        if (reason != null)
            assertThat(decisions
                            .find(input.workspaceId(), Objects.requireNonNull(recorded.get()))
                            .orElseThrow()
                            .state())
                    .isEqualTo(state);
        assertThat(OrganizationJobs.workspace(input.workspaceId()).call(() -> service.record(input)))
                .as("a repeated delivery")
                .isEqualTo(recorded.get());
    }

    @Test
    void shouldKeepVersionAndOccurrenceWhileWaiting() {
        transactions.executeWithoutResult(status -> {
            var input = input();
            UUID id = recordEvent(input);
            var publication = new ItemEventRecorded(input.workspaceId(), id, input.itemId());
            assertThat(decisions.record(publication)).isTrue();
            assertThat(decisions.record(publication)).isFalse();
            var initial = decisions.open(input.workspaceId(), input.itemId()).getFirst();
            assertThat(occasions.claimDue(initial.decidedAt(), Instant.EPOCH, Instant.EPOCH, true, 100, 0))
                    .extracting(ReviewOccasionRepository.DueEvent::getId)
                    .contains(id);
            assertThat(decisions.decide(
                            input.workspaceId(),
                            id,
                            ItemEventState.RECORDED,
                            ItemEventState.WAITING,
                            ReviewRequestReason.BUDGET_EXHAUSTED))
                    .isTrue();
            assertThat(decisions.decide(input.workspaceId(), id, ItemEventState.RECORDED, ItemEventState.STARTED, null))
                    .isFalse();
            var event = event(input.workspaceId(), id);
            assertThat(event.getOccurredAt()).isEqualTo(input.occurredAt());
            assertThat(event.getItemVersion()).isEqualTo(input.itemVersion());
            assertThat(fixtureRows.queryForObject(
                            "SELECT retry_at=decided_at+make_interval(secs=>?) FROM review_occasion WHERE id=?",
                            Boolean.class,
                            properties.pendingRetryAfter().toSeconds(),
                            id))
                    .isTrue();
            assertThat(service.find(input.workspaceId(), id))
                    .contains(new ItemEventView(
                            input.itemId(),
                            new ItemKind("gitlab.work_item"),
                            input.name(),
                            input.itemVersion(),
                            null,
                            event.getRecordedAt()));
            assertThat(decisions.find(input.workspaceId(), id).orElseThrow().state())
                    .isEqualTo(ItemEventState.WAITING);
        });
    }

    @Test
    void shouldRejectForeignWorkspace() {
        var input = input();
        long foreign = workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("event-foreign-" + UUID.randomUUID()))
                .getId();
        assertThatThrownBy(() -> recordEvent(new ItemEventInput(
                        foreign,
                        input.itemId(),
                        input.name(),
                        Objects.requireNonNull(input.itemVersion()),
                        input.occurredAt(),
                        FoundBy.WEBHOOK,
                        null,
                        null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldDeduplicateConcurrentRecorders() throws Exception {
        var input = input();
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(OrganizationJobs.captureCall(() -> {
                start.await();
                return recordEvent(input);
            }));
            var second = executor.submit(OrganizationJobs.captureCall(() -> {
                start.await();
                return recordEvent(input);
            }));
            start.countDown();
            assertThat(first.get(30, TimeUnit.SECONDS)).isEqualTo(second.get(30, TimeUnit.SECONDS));
        }
    }

    @ParameterizedTest
    @EnumSource(
            value = ItemEventState.class,
            names = {"STARTED", "WITHHELD", "EXPIRED"})
    void shouldRefuseForeignDecisionsAndKeepTerminalFactsOnReplay(ItemEventState terminalState) {
        transactions.executeWithoutResult(status -> {
            var input = input();
            UUID id = recordEvent(input);
            long foreign = workspaces
                    .save(WorkspaceTestFixtures.activeWorkspace(
                            "decision-foreign-" + UUID.randomUUID().toString().substring(0, 12)))
                    .getId();
            assertThat(service.find(foreign, id)).isEmpty();
            assertThat(decisions.record(new ItemEventRecorded(foreign, id, input.itemId())))
                    .isFalse();
            assertThat(decisions.record(new ItemEventRecorded(input.workspaceId(), id, input.itemId())))
                    .isTrue();
            var reason = terminalState == ItemEventState.STARTED
                    ? null
                    : terminalState == ItemEventState.EXPIRED
                            ? ReviewRequestReason.PENDING_DEADLINE_EXCEEDED
                            : ReviewRequestReason.OUT_OF_REVIEW_SCOPE;
            assertThat(decisions.decide(input.workspaceId(), id, ItemEventState.RECORDED, terminalState, reason))
                    .isTrue();
            assertThat(recordEvent(input)).isEqualTo(id);
            var terminal = decisions.find(input.workspaceId(), id).orElseThrow();
            assertThat(terminal.state()).isEqualTo(terminalState);
            assertThat(fixtureRows.queryForObject("SELECT reason FROM review_occasion WHERE id=?", String.class, id))
                    .isEqualTo(reason == null ? null : reason.name());
            assertThat(terminal.recordedAt())
                    .isEqualTo(
                            service.find(input.workspaceId(), id).orElseThrow().recordedAt());
            assertThat(decisions.decide(input.workspaceId(), id, terminalState, ItemEventState.STARTED, null))
                    .isFalse();
        });
    }

    @ParameterizedTest
    @CsvSource(
            nullValues = "-",
            value = {
                "RECORDED, -, PENDING_DEADLINE_EXCEEDED",
                "WAITING, BUDGET_EXHAUSTED, PENDING_DEADLINE_EXCEEDED",
                "WAITING, CONSENT_WITHHELD, CONSENT_WITHHELD",
                "WAITING, COMMIT_AUTHOR_UNKNOWN, COMMIT_AUTHOR_UNKNOWN",
                "WAITING, COMMITS_UNREADABLE, COMMITS_UNREADABLE",
            })
    void shouldExpireOnlyPendingEventsAndKeepTheirNativeFacts(
            ItemEventState pendingState,
            @Nullable ReviewRequestReason waitingReason,
            ReviewRequestReason expiredReason) {
        var work = input();
        var now = Instant.now();
        var deadline = now.minus(properties.pendingLapseAfter()).truncatedTo(ChronoUnit.MICROS);
        var recordedAt = deadline.minusSeconds(1);
        // One transaction, so the shared pass never sees an occasion before its state is set.
        var ids = OrganizationJobs.workspace(work.workspaceId())
                .call(() -> Objects.requireNonNull(transactions.execute(status -> {
                    var late = pendingEvent(work, recordedAt, pendingState, waitingReason);
                    // A waiting occasion is due only after an hour, so no pass decides it during this test.
                    var early = pendingEvent(
                            work,
                            deadline.plus(Duration.ofHours(1)),
                            ItemEventState.WAITING,
                            ReviewRequestReason.BUDGET_EXHAUSTED);
                    return List.of(late, early);
                })));
        UUID expiredId = ids.getFirst();
        var version = service.find(work.workspaceId(), expiredId).orElseThrow().itemVersion();

        // The pass binds the workspace of each event, also of events that other tests left. It needs its own
        // transactions.
        pass.advance(now);

        var expired = decisions.find(work.workspaceId(), expiredId).orElseThrow();
        assertThat(expired.state()).isEqualTo(ItemEventState.EXPIRED);
        assertThat(OrganizationJobs.workspace(work.workspaceId())
                        .call(() -> fixtureRows.queryForObject(
                                "SELECT reason FROM review_occasion WHERE id=?", String.class, expiredId)))
                .isEqualTo(expiredReason.name());
        assertThat(expired.itemVersion()).isEqualTo(version);
        assertThat(expired.recordedAt()).isEqualTo(recordedAt);
        assertThat(decisions
                        .find(work.workspaceId(), ids.getLast())
                        .orElseThrow()
                        .state())
                .isEqualTo(ItemEventState.WAITING);
    }

    @ParameterizedTest
    @ValueSource(strings = {ItemKind.GITHUB_PULL_REQUEST, ItemKind.GITLAB_MERGE_REQUEST})
    void shouldKeepOneEditWhenTwoDeliveriesAndSyncReportTheSameVersion(String kind) {
        var item = imported(kind);
        UUID first = recordEvent(keyed(item, "edited", FoundBy.WEBHOOK, "edit-1"));

        assertThat(recordEvent(keyed(item, "edited", FoundBy.WEBHOOK, "edit-2")))
                .isEqualTo(first);
        assertThat(recordEvent(keyed(item, "edited", FoundBy.SYNC, "sync"))).isEqualTo(first);
        assertThat(rows(item, "edited")).isEqualTo(1);
    }

    @Test
    void shouldRecordOneChecksEventForEachSettledRunSetAtOneVersion() {
        var item = imported(ItemKind.GITHUB_PULL_REQUEST);
        UUID first = recordEvent(keyed(item, "ci_completed", FoundBy.WEBHOOK, "checks-a"));
        UUID second = recordEvent(keyed(item, "ci_completed", FoundBy.WEBHOOK, "checks-b"));

        assertThat(second).isNotEqualTo(first);
        assertThat(recordEvent(keyed(item, "ci_completed", FoundBy.SYNC, "checks-a")))
                .isEqualTo(first);
        assertThat(rows(item, "ci_completed")).isEqualTo(2);
    }

    @Test
    void shouldKeepOneEventForEachPartWhenTwoPartsShareAVersion() {
        var item = imported(ItemKind.GITHUB_PULL_REQUEST);
        var whole = keyed(item, "edited", FoundBy.WEBHOOK, "whole");
        var first = keyed(item, "edited", FoundBy.WEBHOOK, "sent").about(new Part("review", "77"));
        var second = keyed(item, "edited", FoundBy.WEBHOOK, "sent").about(new Part("review", "78"));

        var recorded = Stream.of(whole, first, second).map(this::recordEvent).toList();

        assertThat(recorded).doesNotHaveDuplicates();
        assertThat(Stream.of(whole, first, second).map(this::recordEvent)).containsExactlyElementsOf(recorded);
        // A sync that knows another source key finds the event of the same part by its version.
        assertThat(recordEvent(keyed(item, "edited", FoundBy.SYNC, "found").about(new Part("review", "77"))))
                .isEqualTo(recorded.get(1));
        assertThat(rows(item, "edited")).isEqualTo(3);
    }

    @Test
    void shouldPinOneVersionForEachPartThatWaitedForIt() {
        var item = imported(ItemKind.GITHUB_PULL_REQUEST);
        var first = recordEvent(waiting(item, "fence-1", new Part("review", "77")));
        var second = recordEvent(waiting(item, "fence-1", new Part("review", "78")));
        var again = recordEvent(waiting(item, "fence-2", new Part("review", "77")));
        assertThat(List.of(first, second, again)).doesNotHaveDuplicates();
        assertThat(recordEvent(waiting(item, "fence-1", new Part("review", "78"))))
                .isEqualTo(second);

        assertThat(pin(item, first, "fence-1")).isTrue();
        assertThat(pin(item, second, "fence-1")).isTrue();
        assertThat(pin(item, again, "fence-2")).isFalse();
        assertThat(service.find(item.workspaceId(), again).orElseThrow().stop())
                .isEqualTo(ItemEventView.Stop.DUPLICATE_VERSION);
    }

    /** The checks event is the one that can repeat at a version. */
    @Test
    void shouldKeepBothRepeatedEventsAtOneVersionAndEachOnlyOnce() {
        var item = imported(ItemKind.GITHUB_PULL_REQUEST);
        OrganizationJobs.workspace(item.workspaceId()).run(() -> {
            var person = users.saveAndFlush(TestUserFactory.createUser(
                    733L,
                    "asked",
                    providers.saveAndFlush(new IdentityProvider(
                            IdentityProviderType.GITHUB, "https://events-" + UUID.randomUUID() + ".example.test"))));
            var first = keyed(item, "ci_completed", FoundBy.WEBHOOK, "ended-1")
                    .changing(
                            person.getId(),
                            List.of(
                                    ItemEventChange.value("status", Side.OLD, "running"),
                                    ItemEventChange.value("status", Side.NEW, "failed"),
                                    ItemEventChange.person(
                                            "reviewer", Side.NEW, Objects.requireNonNull(person.getId())),
                                    ItemEventChange.item("issue", Side.NEW, item.itemId()),
                                    ItemEventChange.unknown("title", Side.NEW)));
            var second = keyed(item, "ci_completed", FoundBy.WEBHOOK, "ended-2")
                    .changing(null, List.of(ItemEventChange.value("status", Side.NEW, "passed")));

            var recorded = Stream.of(first, second).map(this::recordEvent).toList();

            assertThat(recorded).doesNotHaveDuplicates();
            assertThat(Stream.of(first, second).map(this::recordEvent)).containsExactlyElementsOf(recorded);
            assertThat(changes(recorded.getFirst()))
                    .containsExactly(
                            "1 status OLD running",
                            "2 status NEW failed",
                            "3 reviewer NEW person " + person.getId(),
                            "4 issue NEW item " + item.itemId(),
                            "5 title NEW -");
            assertThat(changes(recorded.getLast())).containsExactly("1 status NEW passed");

            // The account of the person at the provider goes. The events stay, without the person.
            fixtureRows.update("DELETE FROM provider_user WHERE id = ?", person.getId());
            assertThat(changes(recorded.getFirst())).contains("3 reviewer NEW -");
            assertThat(fixtureRows.queryForObject(
                            "SELECT on_behalf_of_user_id FROM item_event WHERE id = ?",
                            Long.class,
                            recorded.getFirst()))
                    .isNull();

            service.forgetEvidence(item.workspaceId(), item.itemId());
            assertThat(changes(recorded.getFirst()))
                    .as("the work left the source, so its words go too")
                    .containsExactly(
                            "1 status OLD -",
                            "2 status NEW -",
                            "3 reviewer NEW -",
                            "4 issue NEW item " + item.itemId(),
                            "5 title NEW -");
        });
    }

    @Test
    void shouldPinTwoRepeatedEventsToOneVersion() {
        var item = imported(ItemKind.GITHUB_PULL_REQUEST);
        OrganizationJobs.workspace(item.workspaceId()).run(() -> {
            var name = EventType.CI_COMPLETED;
            var waiting = Stream.of("ended-1", "ended-2")
                    .map(key -> recordEvent(new ItemEventInput(
                            item.workspaceId(),
                            item.itemId(),
                            name,
                            null,
                            "fence",
                            Instant.now(),
                            FoundBy.WEBHOOK,
                            null,
                            null,
                            null,
                            key,
                            null)))
                    .toList();

            assertThat(waiting).doesNotHaveDuplicates();
            for (var event : waiting)
                assertThat(service.pin(
                                item.workspaceId(),
                                item.itemId(),
                                new ItemEventService.Unresolved(event, name, "fence"),
                                "pinned",
                                null))
                        .isTrue();
        });
    }

    @Test
    void shouldRefuseARepeatedEventWithoutItsOwnIdentity() {
        var item = imported(ItemKind.GITHUB_PULL_REQUEST);
        OrganizationJobs.workspace(item.workspaceId()).run(() -> {
            var unidentified = new ItemEventInput(
                    item.workspaceId(),
                    item.itemId(),
                    EventType.CI_COMPLETED,
                    "test-version",
                    Instant.now(),
                    FoundBy.WEBHOOK,
                    null,
                    null);

            assertThatThrownBy(() -> recordEvent(unidentified)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> fixtureRows.update("""
                INSERT INTO item_event(id, workspace_id, item_id, name, item_version, occurred_at, found_by, once_per_version)
                VALUES (?, ?, ?, 'ci_completed', 'test-version', now(), 'WEBHOOK', false)
                """, UUID.randomUUID(), item.workspaceId(), item.itemId()))
                    .hasMessageContaining("ck_item_event_once_per_version");
        });
    }

    @ParameterizedTest
    @CsvSource(
            nullValues = "-",
            value = {
                "status, NEW, failed, 1, ck_item_event_change_content",
                "status, BEFORE, -, -, character varying(3)",
                "status, ALL, -, -, ck_item_event_change_side",
                "Status, NEW, -, -, ck_item_event_change_field",
            })
    void shouldRefuseAnInvalidChange(
            String field, String side, @Nullable String value, @Nullable Long person, String refusal) {
        var item = imported(ItemKind.GITHUB_PULL_REQUEST);
        OrganizationJobs.workspace(item.workspaceId()).run(() -> {
            var event = recordEvent(keyed(item, "edited", FoundBy.WEBHOOK, "recorded"));

            assertThatThrownBy(() -> fixtureRows.update("""
                INSERT INTO item_event_change(workspace_id, event_id, n, field, side, value, user_id)
                VALUES (?, ?, 1, ?, ?, ?, ?)
                """, item.workspaceId(), event, field, side, value, person))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining(refusal);
        });
    }

    @Test
    void shouldOnlyRemoveWhatARecordedEventChanged() {
        var item = imported(ItemKind.GITHUB_PULL_REQUEST);
        OrganizationJobs.workspace(item.workspaceId()).run(() -> {
            var event = recordEvent(keyed(item, "edited", FoundBy.WEBHOOK, "recorded")
                    .changing(null, List.of(ItemEventChange.value("label", Side.NEW, "bug"))));

            for (String change : List.of("value = 'feature'", "side = 'OLD'", "field = 'state'"))
                assertThatThrownBy(() -> fixtureRows.update(
                                "UPDATE item_event_change SET " + change + " WHERE workspace_id = ? AND event_id = ?",
                                item.workspaceId(),
                                event))
                        .hasMessageContaining("can only be removed");
            assertThat(fixtureRows.update(
                            "UPDATE item_event_change SET value = NULL WHERE workspace_id = ? AND event_id = ?",
                            item.workspaceId(),
                            event))
                    .isEqualTo(1);
        });
    }

    /** A mirror and the retention of a conversation erase evidence in each workspace in one transaction. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepEventsInTheirWorkspaceAndEraseTheirValuesInEach(boolean mirror) {
        var work = List.of(imported(ItemKind.GITHUB_PULL_REQUEST), imported(ItemKind.GITHUB_PULL_REQUEST));
        var recorded = work.stream()
                .map(item -> recordEvent(keyed(item, "edited", FoundBy.WEBHOOK, "recorded")
                        .changing(null, List.of(ItemEventChange.value("label", Side.NEW, "bug")))))
                .toList();
        long other = work.getLast().workspaceId();
        UUID foreign = recorded.getLast();

        OrganizationJobs.workspace(work.getFirst().workspaceId()).run(() -> {
            assertThat(changes(recorded.getFirst())).containsExactly("1 label NEW bug");
            assertThat(changes(foreign)).isEmpty();
            assertThat(fixtureRows.queryForList("SELECT id FROM item_event", UUID.class))
                    .containsExactly(recorded.getFirst());
            assertThat(fixtureRows.update(
                            "UPDATE item_event_change SET value = NULL WHERE workspace_id = ? AND event_id = ?",
                            other,
                            foreign))
                    .isZero();
            assertThatThrownBy(() -> fixtureRows.update("""
                    INSERT INTO item_event_change(workspace_id, event_id, n, field, side)
                    VALUES (?, ?, 2, 'label', 'NEW')
                    """, other, foreign))
                    .hasMessageContaining("row-level security policy");
        });

        transactions.executeWithoutResult(status -> {
            for (var item : work) {
                long workspace = item.workspaceId();
                owners.inWorkspaceJob(workspace, () -> {
                    if (mirror) {
                        long connection = WorkspaceTestFixtures.sourceId(workspace);
                        erasure.onScmMirrorErased(new ScmMirrorErasedEvent(workspace, connection));
                    } else {
                        service.forgetEvidence(workspace, item.itemId());
                    }
                });
            }
        });
        for (int i = 0; i < work.size(); i++) {
            var id = recorded.get(i);
            assertThat(WorkFixtures.inWorkspace(work.get(i).workspaceId(), () -> changes(id)))
                    .containsExactly("1 label NEW -");
        }
    }

    private List<@Nullable String> changes(UUID event) {
        return fixtureRows.queryForList(
                "SELECT n || ' ' || field || ' ' || side || ' '"
                        + " || coalesce(value, 'person ' || user_id, 'item ' || item_id, '-')"
                        + " FROM item_event_change WHERE event_id = ? ORDER BY n",
                String.class,
                event);
    }

    private boolean pin(ItemRef item, UUID event, String fence) {
        return OrganizationJobs.workspace(item.workspaceId())
                .call(() -> service.pin(
                        item.workspaceId(),
                        item.itemId(),
                        new ItemEventService.Unresolved(event, EventType.EDITED, fence),
                        "pinned",
                        null));
    }

    private static ItemEventInput waiting(ItemRef item, String fence, Part part) {
        return new ItemEventInput(
                        item.workspaceId(),
                        item.itemId(),
                        EventType.EDITED,
                        null,
                        fence,
                        Instant.now(),
                        FoundBy.WEBHOOK,
                        null,
                        null)
                .about(part);
    }

    static Stream<Arguments> partsThatTheTableRefuses() {
        return Stream.of(
                Arguments.of("review", null, "ck_item_event_part"),
                Arguments.of(null, "77", "ck_item_event_part"),
                // 600 characters, but 1200 bytes.
                Arguments.of("review", "ü".repeat(600), "ck_item_event_part"),
                Arguments.of("Review", "77", "ck_item_event_part"),
                Arguments.of("review", "1", "uk_item_event_version"));
    }

    @ParameterizedTest
    @MethodSource("partsThatTheTableRefuses")
    void shouldRefuseAnInvalidOrRepeatedPart(@Nullable String type, @Nullable String key, String constraint) {
        var item = imported(ItemKind.GITHUB_PULL_REQUEST);
        OrganizationJobs.workspace(item.workspaceId()).run(() -> {
            recordEvent(keyed(item, "edited", FoundBy.WEBHOOK, "recorded").about(new Part("review", "1")));

            assertThatThrownBy(() ->
                            fixtureRows.update("""
                INSERT INTO item_event(id, workspace_id, item_id, name, item_version, occurred_at, found_by, part_type, part_key)
                VALUES (?, ?, ?, 'edited', 'test-version', now(), 'WEBHOOK', ?, ?)
                """, UUID.randomUUID(), item.workspaceId(), item.itemId(), type, key))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining(constraint);
        });
    }

    @Test
    void shouldNeverChangeThePartOfARecordedEvent() {
        var item = imported(ItemKind.GITHUB_PULL_REQUEST);
        OrganizationJobs.workspace(item.workspaceId()).run(() -> {
            var event = recordEvent(
                    keyed(item, "edited", FoundBy.WEBHOOK, "recorded").about(new Part("review", "1")));

            assertThatThrownBy(() -> fixtureRows.update(
                            "UPDATE item_event SET part_key = '2' WHERE workspace_id = ? AND id = ?",
                            item.workspaceId(),
                            event))
                    .hasMessageContaining("event facts are immutable");
        });
    }

    private ItemRef imported(String kind) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("event-" + UUID.randomUUID()));
        return WorkFixtures.inWorkspace(workspace.getId(), () -> {
            if (kind.equals(ItemKind.GITHUB_PULL_REQUEST)) {
                WorkspaceTestFixtures.connectGitHubApp(connections, workspace, workspace.getId());
            } else {
                WorkspaceTestFixtures.connectGitLab(connections, workspace, "https://gitlab.example.com");
            }
            return WorkFixtures.supply(
                    workspace.getId(),
                    WorkspaceTestFixtures.sourceId(workspace.getId()),
                    new ItemKind(kind),
                    "1",
                    null);
        });
    }

    private static ItemEventInput keyed(ItemRef item, String name, FoundBy foundBy, String sourceKey) {
        return new ItemEventInput(
                item.workspaceId(),
                item.itemId(),
                EventType.of(name),
                "test-version",
                null,
                AT,
                foundBy,
                null,
                null,
                null,
                sourceKey,
                null);
    }

    private int rows(ItemRef item, String name) {
        return OrganizationJobs.workspace(item.workspaceId())
                .call(() -> fixtureRows
                        .queryForList(
                                "SELECT id FROM item_event WHERE workspace_id=? AND item_id=? AND name=?",
                                UUID.class,
                                item.workspaceId(),
                                item.itemId(),
                                name)
                        .size());
    }

    private UUID recordEvent(ItemEventInput event) {
        return WorkFixtures.inWorkspace(event.workspaceId(), () -> writer.record(event));
    }

    private ItemEvent event(long workspace, UUID id) {
        return WorkFixtures.inWorkspace(
                workspace, () -> events.findByIdAndWorkspaceId(id, workspace).orElseThrow());
    }

    private ItemEventInput input() {
        var item = imported("gitlab.work_item");
        long workspace = item.workspaceId();
        return new ItemEventInput(
                workspace, item.itemId(), EventType.NEW_VERSION, "test-version", AT, FoundBy.WEBHOOK, null, null);
    }
}
