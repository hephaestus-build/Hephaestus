package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryDraft;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.platform.errors.JournalPendingException;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.submission.TeamProjectWorkEndController;
import de.tum.cit.aet.hephaestus.work.submission.TeamWorkRetentionController;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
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
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Tag("integration")
class PrivacyJournalOutageIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String WORK_END = "/workspaces/{slug}/admin/team-projects/{teamProjectId}/work-end";

    private PrivacyJournalObjectStore bucket;

    @Autowired
    private ApplicationContext beans;

    @BeforeEach
    void configureABucket() {
        bucket = OwnJournalBucket.configure(beans);
    }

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
    private JdbcTemplate jdbc;

    @Autowired
    private WebTestClient client;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationEntryService entries;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private WorkspaceRepository workspaces;

    @Test
    void shouldWaitForAWorkspaceDeletionFactAndConfirmItOnTheSameRequest() {
        var user = persistUser("journal-requester");
        var workspace =
                createWorkspace("journal-workspace", "Journal workspace", "journal-workspace", AccountType.ORG, user);
        ensureMembership(workspace, user, WorkspaceRole.OWNER);
        var account = accountId(user);
        var thread = conversations.findOrCreateMain(workspace.getId(), account);
        var entry = entries.append(
                workspace.getId(),
                thread.getId(),
                new ConversationEntryDraft(
                        ConversationEntry.Kind.USER,
                        ConversationEntry.Surface.APP,
                        "Delete this question",
                        null,
                        null,
                        null,
                        null));

        when(bucket.store(any(), any())).thenReturn(false);

        expectJournalPending(deleteEntry(workspace.getWorkspaceSlug(), entry.getId(), account));
        assertThat(entries.find(workspace.getId(), entry.getId()).orElseThrow().isRedacted())
                .isTrue();

        when(bucket.store(any(), any())).thenReturn(true);

        deleteEntry(workspace.getWorkspaceSlug(), entry.getId(), account)
                .expectStatus()
                .isNoContent();
        assertThat(jdbc.queryForList("""
                SELECT shipped_at IS NOT NULL FROM privacy_journal
                WHERE kind = 'ENTRY_DELETED' AND refs->>'entryId' = ?
                """, Boolean.class, entry.getId().toString()))
                .containsExactly(true);
    }

    @Test
    void shouldConfirmTheSameGoalDeletionAfterABucketOutage() {
        long account =
                Objects.requireNonNull(persistAccount("Goal journal requester").getId());
        String token = "mock-jwt-member-" + account;
        String path = "/user/personal-goal";
        client.put()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"revision":0,"words":"Private goal for the journal retry"}
                        """)
                .exchange()
                .expectStatus()
                .isOk();

        when(bucket.store(any(), any())).thenReturn(false);
        expectJournalPending(deleteGoal(path, token));
        client.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.words")
                .doesNotExist();

        when(bucket.store(any(), any())).thenReturn(true);
        deleteGoal(path, token).expectStatus().isOk();
        transactions.executeWithoutResult(status -> {
            owners.ofJob(account);
            assertThat(jdbc.queryForList("""
                SELECT j.shipped_at IS NOT NULL AND j.refs = jsonb_build_object('recordId', g.goal_id)
                FROM privacy_journal j
                JOIN personal_goal g ON g.goal_id = j.entry_id
                WHERE j.kind = 'RECORD_DELETED' AND g.account_id = ?
                """, Boolean.class, account)).containsExactly(true);
        });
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
        assertThat(jdbc.queryForList("""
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

    /**
     * A clear of a team project's end waits for its fact. While it is pending, only a repeated clear of the same team
     * project waits for it: an empty clear of another team project, or of the workspace's end, answers at once.
     */
    @Test
    void shouldWaitOnlyForThePendingClearOfTheSameTeamProject() {
        when(bucket.store(any(), any())).thenReturn(true);
        Workspace fixture = WorkspaceTestFixtures.activeWorkspace(
                "journal-work-end-" + UUID.randomUUID().toString().substring(0, 8));
        fixture.setPublicActivityEnabled(false);
        Workspace teamWorkspace = workspaces.save(fixture);
        long workspaceId = Objects.requireNonNull(teamWorkspace.getId());
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", workspaceId);
        long admin = Objects.requireNonNull(persistAccount("Ada Admin").getId());
        workspaceMembershipService.createMembership(teamWorkspace, admin, WorkspaceRole.ADMIN);
        UUID t = UUID.randomUUID();
        UUID u = UUID.randomUUID();
        for (UUID team : List.of(t, u)) {
            jdbc.update(
                    "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                    team,
                    workspaceId);
        }
        client.put()
                .uri(WORK_END, teamWorkspace.getWorkspaceSlug(), u)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + admin))
                .bodyValue(Map.of("endsOn", "2099-02-28", "confirm", true))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        when(bucket.store(any(), any())).thenReturn(false);
        expectJournalPending(clear(teamWorkspace, admin, WORK_END, u));
        clear(teamWorkspace, admin, WORK_END, t).expectStatus().isNoContent().expectBody(Void.class);
        clear(teamWorkspace, admin, "/workspaces/{slug}/admin/team-work/retention", null)
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        expectJournalPending(clear(teamWorkspace, admin, WORK_END, u));

        when(bucket.store(any(), any())).thenReturn(true);
        clear(teamWorkspace, admin, WORK_END, u).expectStatus().isNoContent().expectBody(Void.class);
        // The empty clears and the repeats change nothing, so they write no audit row.
        AuditedRequestCheck.acceptUnchanged(TeamProjectWorkEndController.class, "clear");
        AuditedRequestCheck.acceptUnchanged(TeamWorkRetentionController.class, "clear");
        assertThat(jdbc.queryForList("""
                SELECT shipped_at IS NOT NULL FROM privacy_journal
                WHERE kind = 'TEAM_WORK_END_CHANGED' AND refs->>'teamId' = ? AND (refs->>'cleared')::boolean
                """, Boolean.class, u.toString())).containsExactly(true);
    }

    private WebTestClient.ResponseSpec clear(Workspace workspace, long admin, String route, @Nullable UUID team) {
        return client.delete()
                .uri(
                        route,
                        team == null
                                ? new Object[] {workspace.getWorkspaceSlug()}
                                : new Object[] {workspace.getWorkspaceSlug(), team})
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + admin))
                .exchange();
    }

    private WebTestClient.ResponseSpec deleteGoal(String path, String token) {
        return client.delete()
                .uri(path + "?revision=1")
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    private WebTestClient.ResponseSpec deleteEntry(String slug, UUID entryId, long account) {
        return client.delete()
                .uri("/workspaces/{slug}/conversation/entries/{entryId}", slug, entryId)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange();
    }

    @Test
    void shouldFinishBackgroundCommitCallbacksDuringABucketOutage() {
        UUID id = UUID.randomUUID();
        var callbackRan = new AtomicBoolean();
        when(bucket.store(any(), any())).thenReturn(false);

        transactions.executeWithoutResult(status -> {
            journal.record(id, PrivacyJournalKind.MEMBERSHIP_ENDED, Map.of("workspaceId", 7L, "accountId", 8L));
            TransactionCallbacks.afterCommit(() -> callbackRan.set(true));
        });

        assertThat(callbackRan).isTrue();
        assertThat(jdbc.queryForList(
                        "SELECT shipped_at IS NULL FROM privacy_journal WHERE entry_id = ?", Boolean.class, id))
                .containsExactly(true);
    }

    @Test
    void keepsErasureOnHoldWhileAFactFromAnErasureStepWaitsForTheBucket() {
        var administrator = new Account("Recovery operator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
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
        var refs = Map.<String, Object>of("workspaceId", 7L, "entryId", entryId);
        when(bucket.store(any(), any())).thenReturn(false);
        ScopedValue.where(PrivacyJournalShipping.ERASURE_REQUEST, requestId)
                .run(() -> transactions.executeWithoutResult(
                        status -> journal.record(PrivacyJournalKind.ENTRY_DELETED, refs)));
        ErasureFixtures.run(personData, requestId);
        expectJournalPending(erasureReply(requestId, administratorId, false));
        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.ERASING);

        when(bucket.store(any(), any())).thenReturn(true);
        erasureReply(requestId, administratorId, false).expectStatus().isOk();
        assertThat(shipping.erasurePending(requestId))
                .as("the bucket has every fact of the erasure")
                .isFalse();
    }

    @Test
    void keepsNativeErasureOnHoldWhileExternalCopyConfirmationWaitsForTheBucket() {
        var administrator = new Account("Recovery operator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        var administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var providerId = Objects.requireNonNull(
                IdentityProviderFixtures.provider(providers, IdentityProviderType.GITHUB, "https://github.com")
                        .getId());
        var subject = new PersonIdentity(providerId, "983157561", null);
        var requestId = personData
                .preview(administratorId, null, List.of(subject))
                .request()
                .getId();

        when(bucket.store(any(), any())).thenReturn(true);
        erasureReply(requestId, administratorId, false).expectStatus().isOk();
        // Model an interrupted request that still needs confirmation of external copies.
        jdbc.update("""
                UPDATE person_data_request SET state = 'FAILED', failure_code = 'EXTERNAL_COPIES_REQUIRE_REMOVAL'
                WHERE id = ?
                """, requestId);

        when(bucket.store(any(), any())).thenReturn(false);
        expectJournalPending(erasureReply(requestId, administratorId, true));
        assertThat(removals.isRemoved(providerId, subject.subject(), null)).isTrue();
        ErasureFixtures.run(personData, requestId);
        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.ERASING);
        assertThat(personData.get(requestId).request().getCompletedJson()).isEqualTo("{}");

        when(bucket.store(any(), any())).thenReturn(true);
        erasureReply(requestId, administratorId, true).expectStatus().isOk();
        assertThat(shipping.erasurePending(requestId))
                .as("the bucket has every fact of the erasure")
                .isFalse();
    }

    @Test
    void shouldSuppressProviderIdentityWhenSelfServiceErasureWaitsForTheBucket() {
        var account = accounts.saveAndFlush(new Account("Account pending erasure"));
        long accountId = Objects.requireNonNull(account.getId());
        long providerId = Objects.requireNonNull(
                IdentityProviderFixtures.provider(providers, IdentityProviderType.GITHUB, "https://github.com")
                        .getId());
        String subject = Long.toString(accountId + 1_000_000_000);
        var identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(providerId);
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

        assertThat(removals.isRemoved(providerId, subject, null)).isTrue();
        assertThat(jdbc.queryForList(
                        "SELECT state FROM person_data_request WHERE scope_json::jsonb->>'accountId' = ?",
                        String.class,
                        Long.toString(accountId)))
                .containsExactly(PersonDataRequest.State.ERASING.name());
        assertThat(accounts.findById(accountId).orElseThrow().getDisplayName()).isEqualTo("Account pending erasure");

        var id = Objects.requireNonNull(jdbc.queryForObject("""
                SELECT id FROM person_data_request WHERE scope_json::jsonb->>'accountId' = ?
                """, UUID.class, Long.toString(accountId)));
        ErasureFixtures.run(personData, id);
        assertThat(personData.get(id).request().getState()).isEqualTo(PersonDataRequest.State.ERASING);

        when(bucket.store(any(), any())).thenReturn(true);
        var pending = jdbc.queryForList("""
                SELECT entry_id FROM privacy_journal
                WHERE entry_id = ? OR refs->>'accountId' = ?
                """, UUID.class, id, Long.toString(accountId));
        pending.forEach(entry -> shipping.confirm(Objects.requireNonNull(entry)));
        assertThat(shipping.erasurePending(id))
                .as("the bucket has every fact of the erasure")
                .isFalse();
    }

    @Test
    void shouldQueueTheErasureAheadOfNewCaptures() throws Exception {
        long accountId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Account awaiting erasure")).getId());
        when(bucket.store(any(), any())).thenReturn(true);
        var reply = transactions.execute(status -> {
            jdbc.execute("SELECT pg_advisory_xact_lock_shared(2165, 1)");
            var request = CompletableFuture.supplyAsync(
                    () -> client.delete()
                            .uri("/user")
                            .header("X-Confirm-Delete", Long.toString(accountId))
                            .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + accountId))
                            .exchange(),
                    Thread::startVirtualThread);
            await().atMost(Duration.ofSeconds(2))
                    .until(() -> Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (
                        SELECT 1 FROM pg_locks WHERE locktype = 'advisory'
                            AND database = (SELECT oid FROM pg_database WHERE datname = current_database())
                            AND classid = 2165 AND objid = 1 AND mode = 'ExclusiveLock' AND NOT granted)
                    """, Boolean.class)));
            var lateCapture = CompletableFuture.supplyAsync(
                    () -> jdbc.queryForObject("SELECT pg_try_advisory_xact_lock_shared(2165, 1)", Boolean.class),
                    Thread::startVirtualThread);
            assertThat(lateCapture.join()).isFalse();
            return request;
        });
        Objects.requireNonNull(reply).get(10, TimeUnit.SECONDS).expectStatus().isNoContent();
        assertThat(removals.removedAccounts(Set.of(accountId))).containsExactly(accountId);
    }

    /** The retry takes the oldest facts of the whole table, so this one has a journal of its own. */
    @Test
    void shouldShipLaterFactsEvenWhenTheFirstBatchKeepsFailing() {
        // The roles of the server and of the migration may not create a temporary table.
        var administrator = PostgreSQLTestContainer.administrator();
        var meters = new SimpleMeterRegistry();
        try (var connection = new SingleConnectionDataSource(
                administrator.jdbcUrl(), administrator.username(), administrator.password(), true)) {
            var own = new JdbcTemplate(connection);
            // PostgreSQL finds a temporary table before the table of the same name.
            own.execute("CREATE TEMPORARY TABLE privacy_journal (LIKE public.privacy_journal INCLUDING ALL)");
            var facts = Stream.generate(UUID::randomUUID).limit(26).toList();
            facts.forEach(id -> own.update("""
                    INSERT INTO privacy_journal(entry_id, kind, refs, requires_shipping)
                    VALUES (?, 'MEMBERSHIP_ENDED', '{"workspaceId":7,"accountId":8}', TRUE)
                    """, id));
            var ready = facts.getLast();
            when(bucket.store(any(), any()))
                    .thenAnswer(call -> call.<String>getArgument(0).endsWith(ready + ".json"));
            var retries = new PrivacyJournalShipping(own, mapper, Optional.of(bucket), meters);

            // Ten facts at a time: the third batch reaches the last fact.
            for (int batch = 0; batch < 3; batch++) retries.retry();

            assertThat(own.queryForList(
                            "SELECT entry_id FROM privacy_journal WHERE shipped_at IS NOT NULL", UUID.class))
                    .containsExactly(ready);
        } finally {
            meters.close();
        }
    }

    /**
     * Keep the account without a linked identity, and keep every store: no other case erases such an account through
     * all of them.
     */
    @Test
    void shouldHoldThePersonAndWaitForTheJournalBeforeErasingTheirData() {
        var administrator = new Account("Recovery operator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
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
            var replicaWithoutBucket = new PrivacyJournalShipping(jdbc, mapper, Optional.empty(), meters);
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

        ErasureFixtures.run(personData, id);
        assertThat(personData.get(id).request().getState()).isEqualTo(PersonDataRequest.State.ERASING);
        assertThat(accounts.findById(accountId).orElseThrow().getDisplayName()).isEqualTo("Person on hold");

        when(bucket.store(any(), any())).thenReturn(true);
        erasureReply(id, administratorId, false).expectStatus().isOk();
        completeAfterShipping(id);
        assertThat(accounts.findById(accountId).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETED);
    }

    private void completeAfterShipping(UUID id) {
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            shipping.confirmRecoveryErasure(id);
            ErasureFixtures.run(personData, id);
            assertThat(personData.get(id).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        });
    }

    private WebTestClient.ResponseSpec erasureReply(UUID id, long administratorId, boolean externalCopiesRemoved) {
        return client.post()
                .uri("/admin/person-data/{id}/erase", id)
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + administratorId))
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
