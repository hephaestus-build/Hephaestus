package de.tum.cit.aet.hephaestus.mentor.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.export.AccountExport;
import de.tum.cit.aet.hephaestus.accounts.auth.export.AccountExportRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.export.AccountExportWriter;
import de.tum.cit.aet.hephaestus.accounts.auth.export.ExportGenerationWorker;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class PersonalGoalIntegrationTest extends RealAuthIntegrationTest {
    private static final String GOAL = "/user/personal-goal";
    private static final String WORDS = "Give more specific review feedback.";
    private static final String EDIT = "Explain the reason for one review comment.";

    @Autowired
    private WebTestClient client;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private HephaestusJwtIssuer issuer;

    @Autowired
    private AccountExportRepository exports;

    @MockitoSpyBean
    private AccountExportWriter writer;

    @Autowired
    private ExportGenerationWorker exporter;

    @MockitoSpyBean
    private PersonalGoalExportAdapter goalExport;

    @Autowired
    private PersonalGoalRepository goals;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private ObjectMapper mapper;

    @Test
    void shouldSaveEditAndForgetWithoutAWorkspaceAndRejectEarlierRevisions() {
        var owner = signup();
        String token = token(owner);
        assertThat(read(token)).isEqualTo(new PersonalGoalDTO(0, null, null));
        save(token, 0, WORDS)
                .expectStatus()
                .isOk()
                .expectBody(PersonalGoalDTO.class)
                .isEqualTo(new PersonalGoalDTO(1, WORDS, null));
        save(token, 1, EDIT)
                .expectStatus()
                .isOk()
                .expectBody(PersonalGoalDTO.class)
                .isEqualTo(new PersonalGoalDTO(2, EDIT, null));
        long other = signup();
        assertThat(read(token(other))).isEqualTo(new PersonalGoalDTO(0, null, null));
        var tx = new TransactionTemplate(transactionManager);
        var denied = tx.execute(status -> {
            owners.ofJob(other);
            return goals.findById(owner);
        });
        assertThat(denied).isEmpty();
        client.get().uri(GOAL).exchange().expectStatus().isUnauthorized().expectBody(Void.class);
        client.delete()
                .uri(GOAL + "?revision=2")
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(PersonalGoalDTO.class)
                .isEqualTo(new PersonalGoalDTO(3, null, null));
        save(token, 0, WORDS).expectStatus().isEqualTo(HttpStatus.CONFLICT).expectBody(Void.class);
        assertThat(read(token)).isEqualTo(new PersonalGoalDTO(3, null, null));
    }

    /** Only the workspace of the last save counts. A save without one takes the goal out of every answer. */
    @Test
    void shouldNameTheWorkspaceOfTheLastSaveWhileThePersonIsAMemberThere() {
        long owner = signup();
        String token = token(owner);
        Workspace first = joined(owner);
        Workspace second = joined(owner);

        assertThat(saved(token, 0, WORDS, first.getWorkspaceSlug()))
                .isEqualTo(new PersonalGoalDTO(1, WORDS, in(first)));
        var saved = goalOf(owner);
        assertThat(saved(token, 1, WORDS, second.getWorkspaceSlug()))
                .isEqualTo(new PersonalGoalDTO(2, WORDS, in(second)));
        assertThat(goalOf(owner).getGoalId()).isEqualTo(saved.getGoalId());

        jdbc.update(
                "UPDATE membership SET left_at = now() WHERE workspace_id = ? AND account_id = ?",
                second.getId(),
                owner);
        assertThat(read(token)).isEqualTo(new PersonalGoalDTO(2, WORDS, null));

        assertThat(saved(token, 2, WORDS, first.getWorkspaceSlug()).usedIn()).isEqualTo(in(first));
        assertThat(saved(token, 3, EDIT, null)).isEqualTo(new PersonalGoalDTO(4, EDIT, null));
        assertThat(goalOf(owner).getWorkspaceId()).isNull();

        assertThat(saved(token, 4, EDIT, first.getWorkspaceSlug()).usedIn()).isEqualTo(in(first));
        forget(token, 5)
                .expectStatus()
                .isOk()
                .expectBody(PersonalGoalDTO.class)
                .isEqualTo(new PersonalGoalDTO(6, null, null));
        assertThat(goalOf(owner).getWorkspaceId()).isNull();
    }

    @Test
    void shouldRefuseToSaveAGoalForAWorkspaceThatThePersonIsNotAMemberOf() {
        String token = token(signup());
        Workspace foreign = joined(signup());

        for (String slug : List.of(foreign.getWorkspaceSlug(), "no-such-workspace")) {
            save(token, 0, WORDS, slug)
                    .expectStatus()
                    .isNotFound()
                    .expectBody()
                    .jsonPath("$.detail")
                    .isEqualTo("You are not a member of this workspace.");
        }
        save(token, 0, WORDS, "x".repeat(65)).expectStatus().isBadRequest().expectBody(Void.class);
        assertThat(read(token)).isEqualTo(new PersonalGoalDTO(0, null, null));
    }

    @Test
    void shouldExportTheGoalWithTheWorkspaceWhoseAnswersUseIt() {
        long owner = signup();
        Workspace workspace = joined(owner);
        saved(token(owner), 0, WORDS, workspace.getWorkspaceSlug());
        long export = seedExport(owner);

        exporter.generate(export, owner);

        var json = json(exportOf(owner, export));
        assertThat(json.path("personalGoal").asString()).isEqualTo(WORDS);
        assertThat(json.path("personalGoalWorkspace").asString()).isEqualTo(workspace.getWorkspaceSlug());
    }

    @Test
    void shouldRefuseAnEditAndAForgetAtAnEarlierRevisionOfALiveGoal() {
        long owner = signup();
        String token = token(owner);
        save(token, 0, WORDS).expectStatus().isOk().expectBody(Void.class);
        save(token, 1, EDIT).expectStatus().isOk().expectBody(Void.class);
        var before = goalOf(owner);
        long export = seedExport(owner);
        exporter.generate(export, owner);
        var payload = Objects.requireNonNull(exportOf(owner, export).getPayload());

        save(token, 1, "Replay an edit from an old tab.")
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody(Void.class);
        forget(token, 1).expectStatus().isEqualTo(HttpStatus.CONFLICT).expectBody(Void.class);

        var after = goalOf(owner);
        assertThat(after.getWords()).isEqualTo(EDIT);
        assertThat(after.getRevision()).isEqualTo(2);
        assertThat(after.getGoalId()).isNotNull().isEqualTo(before.getGoalId());
        var kept = exportOf(owner, export);
        assertThat(kept.getStatus()).isEqualTo(AccountExport.Status.READY);
        assertThat(kept.getPayload()).isEqualTo(payload);
    }

    @Test
    void shouldKeepTheGoalIdThroughAnEditAndGiveANewOneToASaveAfterAForget() {
        long owner = signup();
        String token = token(owner);
        save(token, 0, WORDS).expectStatus().isOk().expectBody(Void.class);
        var saved = Objects.requireNonNull(goalOf(owner).getGoalId());
        save(token, 1, EDIT).expectStatus().isOk().expectBody(Void.class);
        assertThat(goalOf(owner).getGoalId()).isEqualTo(saved);

        forget(token, 2).expectStatus().isOk().expectBody(Void.class);
        var forgotten = goalOf(owner);
        assertThat(forgotten.getWords()).isNull();
        // The receipt keeps the forgotten goal's id, so a restore replays the forget by this id.
        assertThat(forgotten.getGoalId()).isEqualTo(saved);

        save(token, 3, WORDS).expectStatus().isOk().expectBody(Void.class);
        var next = goalOf(owner);
        assertThat(next.getWords()).isEqualTo(WORDS);
        assertThat(next.getGoalId()).isNotNull().isNotEqualTo(saved);
    }

    @Test
    void shouldKeepTheGoalWhenTheOwnersSignInIsStale() {
        long owner = signup();
        String freshToken = token(owner);
        save(freshToken, 0, WORDS).expectStatus().isOk().expectBody(Void.class);
        String staleToken = issuer.issue(
                        owner, TokenConstraints.session(null, Instant.now().minusSeconds(3600)), null)
                .value();

        client.delete()
                .uri(GOAL + "?revision=1")
                .headers(headers -> headers.setBearerAuth(staleToken))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.STEP_UP_REQUIRED.uri().toString());
        assertThat(read(freshToken)).isEqualTo(new PersonalGoalDTO(1, WORDS, null));
    }

    @Test
    void shouldKeepTheGoalFromAnInstanceAdmin() {
        long owner = signup();
        String ownerToken = token(owner);
        save(ownerToken, 0, WORDS).expectStatus().isOk().expectBody(Void.class);
        var administrator = new Account("Instance administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        String adminToken =
                token(Objects.requireNonNull(accounts.save(administrator).getId()));

        assertThat(read(adminToken)).isEqualTo(new PersonalGoalDTO(0, null, null));
        client.get()
                .uri(GOAL)
                .headers(headers -> {
                    headers.setBearerAuth(adminToken);
                    // The headers of the removed View as user are refused (ADR 0164).
                    headers.set("X-User-View-Workspace", "test-project");
                    headers.set("X-User-View-Account", Long.toString(owner));
                })
                .exchange()
                .expectStatus()
                .isBadRequest();
        assertThat(read(ownerToken)).isEqualTo(new PersonalGoalDTO(1, WORDS, null));
    }

    @Test
    void shouldAcceptOneOfTwoConcurrentSavesOfTheSameEmptyRevision() throws Exception {
        String token = token(signup());
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> saveStatus(token, WORDS));
            var second = executor.submit(() -> saveStatus(token, EDIT));
            assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(200, 409);
        }
        assertThat(read(token).revision()).isOne();
    }

    @Test
    void shouldExpireOnlyTheOwnersReadyExportWhenTheGoalChanges() {
        long owner = signup();
        long other = signup();
        String ownerToken = token(owner);
        save(ownerToken, 0, WORDS).expectStatus().isOk().expectBody(Void.class);
        save(token(other), 0, "Write one example in a review.")
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        long ownerExport = seedExport(owner);
        long otherExport = seedExport(other);
        exporter.generate(ownerExport, owner);
        exporter.generate(otherExport, other);
        var ownerPayload = Objects.requireNonNull(exportOf(owner, ownerExport).getPayload());
        var otherPayload = Objects.requireNonNull(exportOf(other, otherExport).getPayload());
        assertThat(new String(ownerPayload, StandardCharsets.UTF_8)).contains(WORDS);
        assertThat(new String(otherPayload, StandardCharsets.UTF_8)).doesNotContain(WORDS);

        save(ownerToken, 1, EDIT).expectStatus().isOk().expectBody(Void.class);

        var expired = exportOf(owner, ownerExport);
        assertThat(expired.getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
        assertThat(expired.getPayload()).isNull();
        var kept = exportOf(other, otherExport);
        assertThat(kept.getStatus()).isEqualTo(AccountExport.Status.READY);
        assertThat(kept.getPayload()).isEqualTo(otherPayload);
    }

    /** The export names the workspace too. */
    @Test
    void shouldExpireTheReadyExportWhenOnlyTheWorkspaceOfTheGoalChanges() {
        long owner = signup();
        String token = token(owner);
        save(token, 0, WORDS).expectStatus().isOk().expectBody(Void.class);
        long export = seedExport(owner);
        exporter.generate(export, owner);
        assertThat(exportOf(owner, export).getStatus()).isEqualTo(AccountExport.Status.READY);

        save(token, 1, WORDS, joined(owner).getWorkspaceSlug())
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertThat(exportOf(owner, export).getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
    }

    @Test
    void shouldExpireOnlyTheOwnersReadyExportWhenTheGoalIsForgotten() {
        long owner = signup();
        long other = signup();
        String ownerToken = token(owner);
        save(ownerToken, 0, WORDS).expectStatus().isOk().expectBody(Void.class);
        save(token(other), 0, "Write one example in a review.")
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        long ownerExport = seedExport(owner);
        long otherExport = seedExport(other);
        exporter.generate(ownerExport, owner);
        exporter.generate(otherExport, other);
        assertThat(exportOf(owner, ownerExport).getStatus()).isEqualTo(AccountExport.Status.READY);
        var otherPayload = Objects.requireNonNull(exportOf(other, otherExport).getPayload());

        forget(ownerToken, 1).expectStatus().isOk().expectBody(Void.class);

        assertThat(goalOf(owner).getWords()).isNull();
        var expired = exportOf(owner, ownerExport);
        assertThat(expired.getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
        assertThat(expired.getPayload()).isNull();
        var kept = exportOf(other, otherExport);
        assertThat(kept.getStatus()).isEqualTo(AccountExport.Status.READY);
        assertThat(kept.getPayload()).isEqualTo(otherPayload);
    }

    @Test
    void shouldExpireAnExportThatReadTheGoalBeforeTheForget() throws Exception {
        long owner = signup();
        String token = token(owner);
        save(token, 0, WORDS).expectStatus().isOk().expectBody(Void.class);
        long export = seedExport(owner);
        var workerPid = new CompletableFuture<Integer>();
        var resume = new CountDownLatch(1);
        doAnswer(call -> {
                    var goal = call.callRealMethod();
                    workerPid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                    assertThat(resume.await(30, TimeUnit.SECONDS)).isTrue();
                    return goal;
                })
                .when(goalExport)
                .goal(owner);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var generating = executor.submit(() -> exporter.generate(export, owner));
            Future<Integer> forgetting;
            try {
                int worker = workerPid.get(30, TimeUnit.SECONDS);
                forgetting = executor.submit(() -> forget(token, 1)
                        .expectBody(Void.class)
                        .returnResult()
                        .getStatus()
                        .value());
                // The worker holds the export source fence, so the forget waits on the worker's lock.
                awaitBlockedBy(worker, forgetting);
                assertThat(forgetting).isNotDone();
            } finally {
                resume.countDown();
            }
            generating.get(30, TimeUnit.SECONDS);
            assertThat(forgetting.get(30, TimeUnit.SECONDS)).isEqualTo(200);
        }
        assertThat(goalOf(owner).getWords()).isNull();
        var expired = exportOf(owner, export);
        assertThat(expired.getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
        assertThat(expired.getPayload()).isNull();
    }

    @Test
    void shouldExcludeAGoalForgottenBeforeTheExportTakesTheSourceFence() throws Exception {
        long owner = signup();
        String token = token(owner);
        save(token, 0, WORDS).expectStatus().isOk().expectBody(Void.class);
        long export = seedExport(owner);
        var beforeFence = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        doAnswer(call -> {
                    beforeFence.countDown();
                    assertThat(resume.await(30, TimeUnit.SECONDS)).isTrue();
                    return call.callRealMethod();
                })
                .when(AopTestUtils.<AccountExportWriter>getUltimateTargetObject(writer))
                .finish(eq(export), eq(owner), any(), any());
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var generating = executor.submit(() -> exporter.generate(export, owner));
            try {
                assertThat(beforeFence.await(30, TimeUnit.SECONDS)).isTrue();
                client.delete()
                        .uri(GOAL + "?revision=1")
                        .headers(headers -> headers.setBearerAuth(token))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(Void.class);
            } finally {
                resume.countDown();
            }
            generating.get(30, TimeUnit.SECONDS);
        }
        assertThat(new String(Objects.requireNonNull(exportOf(owner, export).getPayload()), StandardCharsets.UTF_8))
                .doesNotContain(WORDS);
    }

    /** Until a session waits on a lock that the backend {@code pid} holds, or {@code waiting} ends without waiting. */
    private void awaitBlockedBy(int pid, Future<?> waiting) {
        Awaitility.await().atMost(20, TimeUnit.SECONDS).until(() -> {
            jdbc.execute("SELECT pg_stat_clear_snapshot()");
            return waiting.isDone()
                    || Boolean.TRUE.equals(jdbc.queryForObject(
                            "SELECT EXISTS (SELECT FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                            Boolean.class,
                            pid));
        });
    }

    private int saveStatus(String token, String words) {
        return save(token, 0, words)
                .expectBody(Void.class)
                .returnResult()
                .getStatus()
                .value();
    }

    private WebTestClient.ResponseSpec save(String token, long revision, String words) {
        return save(token, revision, words, null);
    }

    private WebTestClient.ResponseSpec save(String token, long revision, String words, @Nullable String workspace) {
        return client.put()
                .uri(GOAL)
                .headers(headers -> headers.setBearerAuth(token))
                .bodyValue(new SavePersonalGoalDTO(revision, words, workspace))
                .exchange();
    }

    private WebTestClient.ResponseSpec forget(String token, long revision) {
        return client.delete()
                .uri(GOAL + "?revision=" + revision)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    private PersonalGoal goalOf(long owner) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            owners.ofJob(owner);
            return goals.findById(owner).orElseThrow();
        }));
    }

    private PersonalGoalDTO read(String token) {
        return Objects.requireNonNull(client.get()
                .uri(GOAL)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(PersonalGoalDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private PersonalGoalDTO saved(String token, long revision, String words, @Nullable String workspace) {
        return Objects.requireNonNull(save(token, revision, words, workspace)
                .expectStatus()
                .isOk()
                .expectBody(PersonalGoalDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private Workspace joined(long account) {
        var workspace = WorkspaceTestFixtures.saveWithSettings(
                workspaces,
                jdbc,
                TestEntities.activeWorkspace(
                        "goal-" + UUID.randomUUID().toString().substring(0, 8)));
        memberships.createMembership(workspace, account, Membership.WorkspaceRole.MEMBER);
        return workspace;
    }

    private static PersonalGoalDTO.UsedIn in(Workspace workspace) {
        return new PersonalGoalDTO.UsedIn(workspace.getWorkspaceSlug(), workspace.getDisplayName());
    }

    private JsonNode json(AccountExport export) {
        return mapper.readTree(Objects.requireNonNull(export.getPayload()));
    }

    private long signup() {
        return Objects.requireNonNull(
                accounts.save(new Account("Goal developer")).getId());
    }

    private String token(long account) {
        return issuer.issue(account, TokenConstraints.session(null, Instant.now()), null)
                .value();
    }

    private long seedExport(long owner) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            owners.ofJob(owner);
            return exports.save(new AccountExport(owner)).getId();
        }));
    }

    private AccountExport exportOf(long owner, long export) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            owners.ofJob(owner);
            return exports.findById(export).orElseThrow();
        }));
    }
}
