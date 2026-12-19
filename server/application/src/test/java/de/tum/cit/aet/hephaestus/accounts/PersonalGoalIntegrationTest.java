package de.tum.cit.aet.hephaestus.accounts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.core.auth.export.AccountExport;
import de.tum.cit.aet.hephaestus.accounts.core.auth.export.AccountExportRepository;
import de.tum.cit.aet.hephaestus.accounts.core.auth.export.ExportBundleAssembler;
import de.tum.cit.aet.hephaestus.accounts.core.auth.export.ExportGenerationWorker;
import de.tum.cit.aet.hephaestus.accounts.core.auth.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.core.auth.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountPersonalGoalExport;
import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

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

    @Autowired
    private ExportGenerationWorker exporter;

    @MockitoSpyBean
    private ExportBundleAssembler assembler;

    @MockitoSpyBean
    private AccountPersonalGoalExport goalExport;

    @Autowired
    private PersonalGoalRepository goals;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void shouldSaveEditAndForgetWithoutAWorkspaceAndRejectEarlierRevisions() {
        var owner = signup();
        String token = token(owner);
        assertThat(read(token)).isEqualTo(new PersonalGoalDTO(0, null));
        save(token, 0, WORDS)
                .expectStatus()
                .isOk()
                .expectBody(PersonalGoalDTO.class)
                .isEqualTo(new PersonalGoalDTO(1, WORDS));
        save(token, 1, EDIT)
                .expectStatus()
                .isOk()
                .expectBody(PersonalGoalDTO.class)
                .isEqualTo(new PersonalGoalDTO(2, EDIT));
        long other = signup();
        assertThat(read(token(other))).isEqualTo(new PersonalGoalDTO(0, null));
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
                .isEqualTo(new PersonalGoalDTO(3, null));
        save(token, 0, WORDS).expectStatus().isEqualTo(HttpStatus.CONFLICT).expectBody(Void.class);
        assertThat(read(token)).isEqualTo(new PersonalGoalDTO(3, null));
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
        assertThat(read(freshToken)).isEqualTo(new PersonalGoalDTO(1, WORDS));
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

        assertThat(read(adminToken)).isEqualTo(new PersonalGoalDTO(0, null));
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
        assertThat(read(ownerToken)).isEqualTo(new PersonalGoalDTO(1, WORDS));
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
                    var words = call.callRealMethod();
                    workerPid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                    assertThat(resume.await(30, TimeUnit.SECONDS)).isTrue();
                    return words;
                })
                .when(goalExport)
                .words(owner);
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
    void shouldReadTheGoalAgainBeforeAnInFlightExportPublishes() throws Exception {
        long owner = signup();
        String token = token(owner);
        save(token, 0, WORDS).expectStatus().isOk().expectBody(Void.class);
        long export = seedExport(owner);
        var assembled = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        doAnswer(call -> {
                    var bundle = call.callRealMethod();
                    assembled.countDown();
                    assertThat(resume.await(30, TimeUnit.SECONDS)).isTrue();
                    return bundle;
                })
                .when(assembler)
                .assemble(owner);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var generating = executor.submit(() -> exporter.generate(export, owner));
            try {
                assertThat(assembled.await(30, TimeUnit.SECONDS)).isTrue();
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
        return client.put()
                .uri(GOAL)
                .headers(headers -> headers.setBearerAuth(token))
                .bodyValue(new SavePersonalGoalDTO(revision, words))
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
