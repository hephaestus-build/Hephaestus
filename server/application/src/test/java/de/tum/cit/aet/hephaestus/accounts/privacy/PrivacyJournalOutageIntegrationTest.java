package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.privacy.ErasureJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.PrivacyJournalReply;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.JournalPendingException;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Tag("integration")
class PrivacyJournalOutageIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @MockitoBean
    private PrivacyJournalObjectStore bucket;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private PrivacyJournalShipping shipping;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private Removals removals;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private PrivacyJournal journal;

    @Autowired
    private JdbcTemplate applicationJdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private WebTestClient client;

    @Autowired
    private ObjectMapper mapper;

    @Test
    @UnboundEntryPoint
    void shouldShipForASuspendedOrganizationWhenTheFirstCannotShip(
            @Autowired OrganizationJobs jobs, @Autowired PrivacyJournalMaintenance maintenance) {
        long first = fixtureSql.first().id();
        var owner = PostgreSQLTestContainer.ownerJdbc();
        long second = Objects.requireNonNull(owner.queryForObject("""
                INSERT INTO organization (host, name, state)
                VALUES ('retry.example.org', 'Retry', 'SUSPENDED') RETURNING id
                """, Long.class));
        for (var organization : jobs.all()) {
            organization
                    .bind()
                    .run(() -> transactions.executeWithoutResult(
                            status -> journal.record(PrivacyJournalKind.WORKSPACE_PURGED, Map.of("workspaceId", 7L))));
        }
        when(bucket.store(any(), any())).thenAnswer(call -> {
            var stored = mapper.readTree(call.<byte[]>getArgument(1));
            long organizationId = stored.path("organizationId").longValue();
            assertThat(organizationId)
                    .isEqualTo(OrganizationJobs.requireCurrent().id());
            return organizationId == second;
        });
        ScheduledLocks.free(applicationJdbc, PrivacyJournalMaintenance.class, "retryShipping");
        maintenance.retryShipping();

        assertThat(owner.queryForList("""
                SELECT organization_id FROM privacy_journal WHERE shipped_at IS NOT NULL
                """, Long.class)).containsExactly(second);
        assertThat(owner.queryForList("""
                SELECT organization_id FROM privacy_journal
                WHERE shipped_at IS NULL AND shipping_attempted_at IS NOT NULL
                """, Long.class)).containsExactly(first);
    }

    @Test
    void shouldConfirmTheSameGoalDeletionAfterABucketOutage() {
        long account =
                Objects.requireNonNull(persistAccount("Goal journal requester").getId());
        String token = "mock-jwt-member-" + account;
        String path = "/user/plans/goals";
        client.post()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"words":"Private goal for the journal retry"}
                        """)
                .exchange()
                .expectStatus()
                .isOk();
        var goal = Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(account);
            return fixtureRows.queryForObject("SELECT id FROM plan_goal WHERE account_id = ?", UUID.class, account);
        }));

        when(bucket.store(any(), any())).thenReturn(false);
        expectJournalPending(deleteGoal(goal, token));
        client.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .json("[]", JsonCompareMode.STRICT);

        when(bucket.store(any(), any())).thenReturn(true);
        deleteGoal(goal, token).expectStatus().isOk();
        assertThat(fixtureRows.queryForList("""
                SELECT shipped_at IS NOT NULL AND refs = jsonb_build_object('recordId', entry_id)
                FROM privacy_journal WHERE kind = 'RECORD_DELETED' AND entry_id = ?
                """, Boolean.class, goal)).containsExactly(true);
    }

    @Test
    void shouldConfirmTheDeletionOfAMergedNoteOnlyWithEachNoteThatItTookIn() {
        long account =
                Objects.requireNonNull(persistAccount("Merged note requester").getId());
        var note = UUID.randomUUID();
        var joined = UUID.randomUUID();
        transactions.executeWithoutResult(status -> {
            owners.ofJob(account);
            fixtureRows.update("""
                INSERT INTO own_note (id, account_id, text, revision, joined_ids)
                VALUES (?, ?, 'Private words of two accounts', 1, ARRAY[?]::uuid[])
                """, note, account, joined);
        });

        // The retry comes before the background shipping, for the note and for the one that it took in.
        when(bucket.store(any(), any())).thenReturn(false);
        expectJournalPending(deleteNote(account, note));
        expectJournalPending(deleteNote(account, note));
        expectJournalPending(deleteNote(account, joined));

        when(bucket.store(any(), any())).thenReturn(true);
        deleteNote(account, joined).expectStatus().isOk().expectBody(Void.class);
        assertThat(fixtureRows.queryForList("""
                SELECT shipped_at IS NOT NULL AND entry_id = ? AND refs->'joinedIds' = jsonb_build_array(?::text)
                FROM privacy_journal
                WHERE kind = 'RECORD_DELETED' AND refs->>'recordId' = ?
                """, Boolean.class, note, joined.toString(), note.toString()))
                .containsExactly(true);
    }

    private WebTestClient.ResponseSpec deleteNote(long account, UUID id) {
        return client.delete()
                .uri("/user/profile/notes/" + id + "?revision=1")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange();
    }

    @Test
    void shouldConfirmTheSameAiChoiceAfterABucketOutage() {
        long account =
                Objects.requireNonNull(persistAccount("AI choice requester").getId());

        when(bucket.store(any(), any())).thenReturn(false);
        expectJournalPending(refuseAi(account));
        assertThat(accounts.findById(account).orElseThrow().getAiChoice())
                .as("the choice counts while its copy is pending")
                .isEqualTo(AiChoice.NO_AI);
        expectJournalPending(refuseAi(account));

        when(bucket.store(any(), any())).thenReturn(true);
        refuseAi(account).expectStatus().isOk().expectBody(Void.class);
        assertThat(fixtureRows.queryForList("""
                SELECT shipped_at IS NOT NULL FROM privacy_journal
                WHERE kind = 'AI_CHOICE_NARROWED' AND (refs->>'accountId')::bigint = ?
                """, Boolean.class, account)).containsExactly(true);
    }

    private WebTestClient.ResponseSpec refuseAi(long account) {
        return client.put()
                .uri("/user/ai-choice")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .bodyValue(Map.of("choice", "NO_AI", "wordingVersion", "2026-12-23"))
                .exchange();
    }

    private WebTestClient.ResponseSpec deleteGoal(UUID goal, String token) {
        return client.delete()
                .uri("/user/plans/goals/{id}?revision=1", goal)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    @Test
    void shouldFinishBackgroundCommitCallbacksDuringABucketOutage() {
        UUID id = UUID.randomUUID();
        var callbackRan = new AtomicBoolean();
        when(bucket.store(any(), any())).thenReturn(false);

        transactions.executeWithoutResult(status -> {
            journal.record(
                    id,
                    PrivacyJournalKind.MEMBERSHIP_ENDED,
                    Map.of("workspaceId", 7L, "accountId", 8L, "endedBy", "ADMIN"));
            TransactionCallbacks.afterCommit(() -> callbackRan.set(true));
        });

        assertThat(callbackRan).isTrue();
        assertThat(fixtureRows.queryForList(
                        "SELECT shipped_at IS NULL FROM privacy_journal WHERE entry_id = ?", Boolean.class, id))
                .containsExactly(true);
    }

    @Test
    void keepsErasureOnHoldWhileAFactFromAnErasureStepWaitsForTheBucket() {
        var administrator = new Account("Recovery operator");
        administrator.setOrganizationAdmin(true);
        var administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var accountId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Person on hold")).getId());
        var requestId = personData
                .preview(administratorId, accountId, List.of())
                .request()
                .getId();

        when(bucket.store(any(), any())).thenReturn(true);
        erasureReply(requestId, administratorId, false).expectStatus().isOk();

        var entryId = UUID.randomUUID();
        var refs = Map.<String, Object>of("recordId", entryId);
        when(bucket.store(any(), any())).thenReturn(false);
        ScopedValue.where(ErasureJournal.ERASURE_REQUEST, requestId)
                .run(() -> transactions.executeWithoutResult(
                        status -> journal.record(PrivacyJournalKind.RECORD_DELETED, refs)));
        personData.run(requestId);
        expectJournalPending(erasureReply(requestId, administratorId, false));
        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.ERASING);

        when(bucket.store(any(), any())).thenReturn(true);
        erasureReply(requestId, administratorId, false).expectStatus().isOk();
        completeAfterShipping(requestId);
    }

    @Test
    void keepsNativeErasureOnHoldWhileExternalCopyConfirmationWaitsForTheBucket() {
        var administrator = new Account("Recovery operator");
        administrator.setOrganizationAdmin(true);
        var administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var serverId = Objects.requireNonNull(providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() ->
                        providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")))
                .getId());
        var subject = new PersonIdentity(serverId, "983157561", null);
        var requestId = personData
                .preview(administratorId, null, List.of(subject))
                .request()
                .getId();

        when(bucket.store(any(), any())).thenReturn(true);
        erasureReply(requestId, administratorId, false).expectStatus().isOk();
        // Model an interrupted request that still needs confirmation of external copies.
        fixtureRows.update("""
                UPDATE person_data_request SET state = 'FAILED', failure_code = 'EXTERNAL_COPIES_REQUIRE_REMOVAL'
                WHERE id = ?
                """, requestId);

        when(bucket.store(any(), any())).thenReturn(false);
        expectJournalPending(erasureReply(requestId, administratorId, true));
        assertThat(removals.isRemoved(serverId, subject.subject(), null)).isTrue();
        personData.run(requestId);
        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.ERASING);
        assertThat(personData.get(requestId).request().getCompletedJson()).isEqualTo("{}");

        when(bucket.store(any(), any())).thenReturn(true);
        erasureReply(requestId, administratorId, true).expectStatus().isOk();
        completeAfterShipping(requestId);
    }

    @Test
    void shouldSuppressProviderIdentityWhenSelfServiceErasureWaitsForTheBucket() {
        var account = accounts.saveAndFlush(new Account("Account pending erasure"));
        long accountId = Objects.requireNonNull(account.getId());
        long serverId = Objects.requireNonNull(providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() ->
                        providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")))
                .getId());
        String subject = Long.toString(accountId + 1_000_000_000);
        var identity = new Identity();
        identity.setAccount(account);
        identity.setServerId(serverId);
        identity.setProviderUserKey(subject);
        identity.setProviderTeamId("");
        identities.saveAndFlush(identity);
        String token = "mock-jwt-member-" + accountId;
        when(bucket.store(any(), any())).thenReturn(false);

        client.delete()
                .uri("/user")
                .header("X-Confirm-Delete", Long.toString(accountId))
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isEqualTo(503)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.JOURNAL_PENDING.uri().toString());

        assertThat(removals.isRemoved(serverId, subject, null)).isTrue();
        assertThat(fixtureRows.queryForList(
                        "SELECT state FROM person_data_request WHERE scope_json::jsonb->>'accountId' = ?",
                        String.class,
                        Long.toString(accountId)))
                .containsExactly(PersonDataRequest.State.ERASING.name());
        assertThat(accounts.findById(accountId).orElseThrow().getDisplayName()).isEqualTo("Account pending erasure");

        var id = Objects.requireNonNull(fixtureRows.queryForObject("""
                SELECT id FROM person_data_request WHERE scope_json::jsonb->>'accountId' = ?
                """, UUID.class, Long.toString(accountId)));
        personData.run(id);
        assertThat(personData.get(id).request().getState()).isEqualTo(PersonDataRequest.State.ERASING);

        when(bucket.store(any(), any())).thenReturn(true);
        var pending = fixtureRows.queryForList("""
                SELECT entry_id FROM privacy_journal
                WHERE entry_id = ? OR refs->>'accountId' = ?
                """, UUID.class, id, Long.toString(accountId));
        pending.forEach(entry -> shipping.confirm(Objects.requireNonNull(entry)));
        completeAfterShipping(id);
    }

    @Test
    void shouldReturnPromptlyWhenACaptureHoldsTheCopyFence() {
        long accountId = Objects.requireNonNull(accounts.saveAndFlush(new Account("Account with a capture in progress"))
                .getId());
        String token = "mock-jwt-member-" + accountId;

        transactions.executeWithoutResult(status -> {
            fixtureRows.execute("SELECT pg_advisory_xact_lock_shared(2165, 1)");
            client.mutate()
                    .responseTimeout(Duration.ofSeconds(4))
                    .build()
                    .delete()
                    .uri("/user")
                    .header("X-Confirm-Delete", Long.toString(accountId))
                    .headers(headers -> headers.setBearerAuth(token))
                    .exchange()
                    .expectStatus()
                    .isEqualTo(409);
        });

        assertThat(accounts.findById(accountId).orElseThrow().getStatus()).isEqualTo(Account.Status.ACTIVE);
        assertThat(removals.removedAccounts(Set.of(accountId))).isEmpty();
        verifyNoInteractions(bucket);
    }

    @Test
    void shouldQueueTheErasureAheadOfNewCaptures() throws Exception {
        long accountId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Account awaiting erasure")).getId());
        when(bucket.store(any(), any())).thenReturn(true);
        var reply = transactions.execute(status -> {
            fixtureRows.execute("SELECT pg_advisory_xact_lock_shared(2165, 1)");
            var request = CompletableFuture.supplyAsync(() -> client.delete()
                    .uri("/user")
                    .header("X-Confirm-Delete", Long.toString(accountId))
                    .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + accountId))
                    .exchange());
            await().atMost(Duration.ofSeconds(2))
                    .until(() -> Boolean.TRUE.equals(fixtureRows.queryForObject("""
                    SELECT EXISTS (
                        SELECT 1 FROM pg_locks WHERE locktype = 'advisory'
                            AND classid = 2165 AND objid = 1 AND mode = 'ExclusiveLock' AND NOT granted)
                    """, Boolean.class)));
            var lateCapture = CompletableFuture.supplyAsync(() ->
                    fixtureRows.queryForObject("SELECT pg_try_advisory_xact_lock_shared(2165, 1)", Boolean.class));
            assertThat(lateCapture.join()).isFalse();
            return request;
        });
        Objects.requireNonNull(reply).get(10, TimeUnit.SECONDS).expectStatus().isNoContent();
        assertThat(removals.removedAccounts(Set.of(accountId))).containsExactly(accountId);
    }

    @Test
    void shouldShipLaterFactsEvenWhenTheFirstBatchKeepsFailing() {
        var ready = UUID.randomUUID();
        var rejected = UUID.randomUUID();
        var refs = Map.<String, Object>of("workspaceId", 7L, "accountId", 8L, "endedBy", "ADMIN");
        transactions.executeWithoutResult(status -> {
            journal.record(rejected, PrivacyJournalKind.MEMBERSHIP_ENDED, refs);
            for (int i = 0; i < 24; i++) journal.record(PrivacyJournalKind.MEMBERSHIP_ENDED, refs);
            journal.record(ready, PrivacyJournalKind.MEMBERSHIP_ENDED, refs);
        });
        when(bucket.store(any(), any()))
                .thenAnswer(call -> call.<String>getArgument(0).endsWith(ready + ".json"));

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            fixtureSql.first().bind().run(shipping::retry);
            assertThat(fixtureRows.queryForList(
                            "SELECT shipped_at IS NOT NULL FROM privacy_journal WHERE entry_id = ?",
                            Boolean.class,
                            ready))
                    .containsExactly(true);
        });
        assertThat(fixtureRows.queryForList(
                        "SELECT shipped_at IS NULL FROM privacy_journal WHERE entry_id = ?", Boolean.class, rejected))
                .containsExactly(true);
    }

    @Test
    void shouldHoldThePersonAndWaitForTheJournalBeforeErasingTheirData() {
        var administrator = new Account("Recovery operator");
        administrator.setOrganizationAdmin(true);
        var administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var accountId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Person on hold")).getId());

        var id = personData
                .preview(administratorId, accountId, List.of())
                .request()
                .getId();
        when(bucket.store(any(), any())).thenReturn(false);
        expectJournalPending(erasureReply(id, administratorId, false));

        var meters = new SimpleMeterRegistry();
        try {
            var replicaWithoutBucket =
                    new PrivacyJournalShipping(applicationJdbc, mapper, Optional.empty(), meters, transactions);
            assertThat(replicaWithoutBucket.erasurePending(id)).isTrue();
            assertThat(replicaWithoutBucket.accountErasurePending(accountId)).isTrue();
            assertThatThrownBy(() -> new PrivacyJournalReply(replicaWithoutBucket).invoke(() -> {
                        replicaWithoutBucket.pendingErasureReply(id);
                        return null;
                    }))
                    .isInstanceOf(JournalPendingException.class);
        } finally {
            meters.close();
        }
        assertThat(removals.removedAccounts(Set.of(accountId))).containsExactly(accountId);
        Boolean canIssue = transactions.execute(status -> accounts.lockForIssuance(accountId));
        assertThat(canIssue).isFalse();

        personData.run(id);
        assertThat(personData.get(id).request().getState()).isEqualTo(PersonDataRequest.State.ERASING);
        assertThat(accounts.findById(accountId).orElseThrow().getDisplayName()).isEqualTo("Person on hold");

        when(bucket.store(any(), any())).thenReturn(true);
        erasureReply(id, administratorId, false).expectStatus().isOk();
        completeAfterShipping(id);
        assertThat(accounts.findById(accountId).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETED);
    }

    private void completeAfterShipping(UUID id) {
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            var state = fixtureSql.first().bind().call(() -> {
                shipping.retry();
                personData.run(id);
                return personData.get(id).request().getState();
            });
            assertThat(state).isEqualTo(PersonDataRequest.State.COMPLETE);
        });
    }

    private WebTestClient.ResponseSpec erasureReply(UUID id, long administratorId, boolean externalCopiesRemoved) {
        return client.post()
                .uri("/admin/person-data/{id}/erase", id)
                .headers(headers -> headers.setBearerAuth("mock-jwt-organization-admin-" + administratorId))
                .bodyValue(Map.of("externalCopiesRemoved", externalCopiesRemoved))
                .exchange();
    }

    private static void expectJournalPending(WebTestClient.ResponseSpec reply) {
        reply.expectStatus()
                .isEqualTo(503)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.JOURNAL_PENDING.uri().toString());
    }
}
