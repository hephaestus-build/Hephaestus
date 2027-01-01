package de.tum.cit.aet.hephaestus.accounts.auth.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.ExportRunner;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.PrivacyJobMetrics;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Current;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.ai.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.mentoring.adapter.FeedbackExportAdapter;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailures;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.testconfig.EmptyConversationHistory;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SessionStores;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * #5622: while another person's erasure is admitted and not complete, the account export keeps the dates of the
 * feedback that the erasure froze and the account's own responses, and leaves out the feedback's text and pieces. The
 * erasure's admission expires a ready export that holds them, whichever of the two takes the owner's export fence first.
 *
 * <p>The teammate's feedback comes from a review whose evidence copied the erased developer's data, as the erasure
 * selects it. The teammate's other feedback names no one else.
 */
class ErasurePendingAccountExportIntegrationTest extends AbstractWorkspaceIntegrationTest
        implements EmptyConversationHistory {
    private static final Instant AT = Instant.parse("2026-01-01T00:00:00Z");
    private static final String DERIVED = "Pin the base image by digest in the release workflow.";
    private static final String PIECE = "Posted on the merge request.";
    private static final String OWN = "Name each test after the behaviour it checks.";
    private static final String RESPONSE = "I pinned it.";

    @Autowired
    private PersonDataService personData;

    @Autowired
    private EntityManager entities;

    @Autowired
    private PracticeModelTestFixtures modelFixtures;

    @Autowired
    private FeedbackExportAdapter feedbackExport;

    @Autowired
    private ExportRunner runner;

    @Autowired
    private ExportGenerationWorker worker;

    @Autowired
    private AccountExportRepository exports;

    @Autowired
    private AccountExportWriter writer;

    @Autowired
    private OwnerScope ownerScope;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private RuntimeClient runtime;

    @Autowired
    private JdbcTemplate jdbc;

    private Workspace workspace;
    private long teammate;
    private long administrator;
    private PersonIdentity erased;
    private UUID derived;
    private UUID own;

    @BeforeEach
    void setUpTeammateFeedback() {
        var developer = persistUser("export-pending-teammate");
        workspace = createWorkspace("export-pending", "Hephaestus", "export-pending-org", AccountType.ORG, developer);
        teammate = accountId(developer);
        administrator =
                Objects.requireNonNull(persistInstanceAdmin("Administrator").getId());
        var provider = gitProviderRepository.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://export-pending.example"));
        userRepository.saveAndFlush(TestUserFactory.createUser(5622L, "erased-developer", provider));
        erased = new PersonIdentity(Objects.requireNonNull(provider.getId()), "5622", null);

        var copying = modelFixtures.work(workspace, "export-pending-practice", "github.pull_request", 56_221L);
        var copyingCheck = modelFixtures.check(copying, teammate, "Derived check");
        // Admission records the people that a copying check's receipt names as the check's own copied identities.
        modelFixtures.copied(copyingCheck, new PersonCopyIdentity("GITLAB", provider.getServerUrl(), "5622", null));
        derived = delivered(copyingCheck, DERIVED, AT);
        copy(derived, PIECE);
        response(derived, RESPONSE, AT.plusSeconds(20));

        var unrelated = modelFixtures.work(workspace, "export-pending-own", "github.pull_request", 56_222L);
        own = delivered(modelFixtures.check(unrelated, teammate, "Own check"), OWN, AT.plusSeconds(1));
        copy(own, "The teammate's own piece.");
        // A later time, so the export orders the two responses the same way in every run.
        response(own, "Done.", AT.plusSeconds(21));
    }

    enum Active {
        ERASING,
        FAILED
    }

    /** Rows 1, 2 and 4: frozen feedback keeps its dates and responses; the teammate's other feedback is whole. */
    @ParameterizedTest
    @EnumSource(Active.class)
    void shouldLeaveOutTheTextOfFrozenFeedbackWhileTheErasureIsActive(Active state) {
        UUID request = admit();
        assertThat(request(request).getSelectionsJson())
                .as("the erasure froze the feedback through its copied identity")
                .contains(derived.toString())
                .doesNotContain(own.toString());
        if (state == Active.FAILED) fail(request);

        var received = received();

        assertThat(received)
                .extracting(FeedbackExportAdapter.Received::feedbackId)
                .containsExactly(derived, own);
        assertThat(received.getFirst()).satisfies(row -> {
            assertThat(row.erasurePending()).isTrue();
            assertThat(row.body()).isNull();
            assertThat(row.pieces()).isEmpty();
            assertThat(row.deliveredAt()).isEqualTo(AT);
            assertThat(row.withdrawnAt()).isNull();
        });
        assertThat(received.getLast()).satisfies(row -> {
            assertThat(row.erasurePending()).isFalse();
            assertThat(row.body()).isEqualTo(OWN);
            assertThat(row.pieces())
                    .extracting(FeedbackExportAdapter.Piece::body)
                    .containsExactly("The teammate's own piece.");
        });
        assertThat(feedbackExport.responses(teammate))
                .extracting(FeedbackExportAdapter.Response::feedbackId, FeedbackExportAdapter.Response::comment)
                .as("the teammate's responses are the teammate's own words")
                .containsExactly(tuple(derived, RESPONSE), tuple(own, "Done."));
        assertThat(mapper.writeValueAsString(received)).doesNotContain(DERIVED, PIECE);
    }

    /** Row 3: a preview freezes nothing yet. */
    @Test
    void shouldExportTheTextWhileTheRequestIsAPreview() {
        personData.preview(administrator, null, List.of(erased));

        assertThat(received())
                .filteredOn(row -> row.feedbackId().equals(derived))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.erasurePending()).isFalse();
                    assertThat(row.body()).isEqualTo(DERIVED);
                    assertThat(row.pieces())
                            .extracting(FeedbackExportAdapter.Piece::body)
                            .containsExactly(PIECE);
                });
    }

    /** Row 5: the basis step ran before the stop, so only the frozen feedback selection still names the feedback. */
    @Test
    void shouldLeaveOutTheTextAfterTheBasisStepDeletedTheBasis() {
        fail(admit());
        jdbc.update("DELETE FROM text_source WHERE feedback_id=?", derived);

        assertThat(received())
                .filteredOn(row -> row.feedbackId().equals(derived))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.erasurePending()).isTrue();
                    assertThat(row.body()).isNull();
                });
    }

    /** A withdrawn feedback that the erasure froze keeps its withdrawal date and stays without text. */
    @Test
    void shouldKeepTheWithdrawalOfFrozenFeedback() {
        jdbc.update(
                "INSERT INTO feedback_decision(id,workspace_id,feedback_id,action,actor_account_id,reason,decided_at)"
                        + " VALUES (?,?,?,'WITHDRAW',?,'Wrong wording',?)",
                UUID.randomUUID(),
                workspace.getId(),
                derived,
                administrator,
                Timestamp.from(AT.plusSeconds(60)));
        fail(admit());

        assertThat(received())
                .filteredOn(row -> row.feedbackId().equals(derived))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.erasurePending()).isTrue();
                    assertThat(row.withdrawnAt()).isEqualTo(AT.plusSeconds(60));
                    assertThat(row.body()).isNull();
                    assertThat(row.pieces()).isEmpty();
                });
    }

    /** Row 6: an instance admin's erasure expires the ready export that holds the frozen text. */
    @Test
    void shouldExpireTheReadyExportWhenAnAdministratorAdmitsTheErasure() {
        long ready = readyExport(teammate);
        assertThat(payload(ready, teammate)).contains(DERIVED);

        admit();

        assertExpired(ready, teammate);
        long fresh = readyExport(teammate);
        assertThat(payload(fresh, teammate)).contains(OWN).doesNotContain(DERIVED, PIECE);
    }

    /** Row 7: a self-service deletion inserts its request as erasing, and that insert expires the export too. */
    @Test
    void shouldExpireTheReadyExportWhenASelfServiceDeletionInsertsAnErasingRequest() {
        long ready = readyExport(teammate);
        var preview = personData.preview(administrator, null, List.of(erased));
        String selections = Objects.requireNonNull(preview.request().getSelectionsJson());

        var inserted = new PersonDataRequest();
        inserted.setScopeJson(preview.request().getScopeJson());
        inserted.setSelectionsJson(selections);
        inserted.setCountsJson(preview.request().getCountsJson());
        inserted.startErasure(null);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> entities.persist(inserted));

        assertExpired(ready, teammate);
    }

    /** Row 8: an erasure that froze none of an account's feedback leaves that account's export ready. */
    @Test
    void shouldKeepTheReadyExportOfAnAccountWhoseFeedbackTheErasureDidNotFreeze() {
        jdbc.update("DELETE FROM text_source WHERE feedback_id=?", derived);
        jdbc.update("DELETE FROM feedback_response WHERE feedback_id=?", derived);
        jdbc.update("DELETE FROM feedback_copy WHERE feedback_id=?", derived);
        jdbc.update("DELETE FROM feedback WHERE id=?", derived);
        long ready = readyExport(teammate);

        admit();

        assertThat(read(ready, teammate).getStatus()).isEqualTo(AccountExport.Status.READY);
    }

    /** Row 9: resuming a stopped erasure expires again what was exported while it was stopped, and fails nothing. */
    @Test
    void shouldExpireAnExportBuiltWhileStoppedWhenTheErasureResumes() {
        UUID request = admit();
        fail(request);
        long whileStopped = readyExport(teammate);
        assertThat(payload(whileStopped, teammate)).doesNotContain(DERIVED);

        personData.requestErasure(request, administrator, true, false);

        assertThat(request(request).getState()).isEqualTo(PersonDataRequest.State.ERASING);
        assertExpired(whileStopped, teammate);
    }

    /** A generation that read the text before the admission publishes first; the admission's commit expires it. */
    @Test
    void shouldExpireWhatAGenerationPublishesWhileTheAdmissionWaitsForIt() throws Exception {
        long exportId = seedExport(teammate);
        var preview = personData.preview(administrator, null, List.of(erased));
        UUID request = preview.request().getId();
        var read = new CompletableFuture<Integer>();
        var publish = new CompletableFuture<Void>();
        var pausing = mock(ExportRunner.class);
        var current = new Current(teammate);
        when(pausing.render(current, null)).thenAnswer(call -> {
            var file = runner.render(current, null);
            read.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
            publish.join();
            return file;
        });

        var generation = CompletableFuture.runAsync(() -> worker(pausing).generate(exportId, teammate));
        CompletableFuture<Void> admission;
        try {
            int workerPid = read.get(30, TimeUnit.SECONDS);
            admission =
                    CompletableFuture.runAsync(() -> personData.requestErasure(request, administrator, true, false));
            awaitBlockedBy(workerPid, admission);
            assertThat(admission).isNotDone();
        } finally {
            publish.complete(null);
        }
        generation.get(30, TimeUnit.SECONDS);
        admission.get(30, TimeUnit.SECONDS);

        assertExpired(exportId, teammate);
    }

    /** An admission that holds the fence first makes a generation read after it commits, so it leaves out the text. */
    @Test
    void shouldReadAfterAnOpenAdmissionForAnExportGeneratedDuringIt() throws Exception {
        var preview = personData.preview(administrator, null, List.of(erased));
        UUID request = preview.request().getId();
        var admission = HeldTransaction.holdIn(new TransactionTemplate(transactionManager), jdbc, () -> {
            personData.requestErasure(request, administrator, true, false);
            entities.flush();
        });
        long exportId = seedExport(teammate);
        var generation = CompletableFuture.runAsync(() -> worker.generate(exportId, teammate));
        admission.commitAfter(generation, () -> assertThat(generation).isNotDone());
        generation.get(30, TimeUnit.SECONDS);

        assertThat(read(exportId, teammate).getStatus()).isEqualTo(AccountExport.Status.READY);
        assertThat(payload(exportId, teammate)).contains(OWN).doesNotContain(DERIVED, PIECE);
    }

    /**
     * The teammate's Mentor can repeat the erased person's work. While the runtime cannot hear of the erasure, the export
     * is refused or leaves the answer out.
     */
    @ParameterizedTest
    @EnumSource(Active.class)
    void shouldNotExportWhatAMentorRepeatsWhileTheErasureIsStopped(Active state) {
        workOfTheErasedPerson();
        var sessions = new SessionStores(runtime, mapper);
        sessions.saidNow(workspace.getId(), teammate);
        personData.preview(administrator, null, List.of(erased));
        assertThat(currentExport())
                .as("a preview erases nothing")
                .contains(SessionStores.REPEATED, SessionStores.UNRELATED);

        sessions.pause(true);
        UUID request = admit();
        if (state == Active.FAILED) fail(request);

        assertThat(currentExport()).doesNotContain(SessionStores.REPEATED);

        sessions.pause(false);
        if (state == Active.FAILED) personData.requestErasure(request, administrator, true, false);
        personData.run(request);
        assertThat(request(request).getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(sessions.of(workspace.getId(), teammate)).containsExactly(SessionStores.UNRELATED);
        assertThat(currentExport()).contains(SessionStores.UNRELATED).doesNotContain(SessionStores.REPEATED);
    }

    /**
     * No reader has feedback, so only their Mentor can carry the erased person's words. A Mentor that looked at nothing
     * loses its export too, because the admission does not wait for the runtime to tell the two apart.
     */
    @Test
    void shouldExpireTheReadyExportsOfTheWorkspaceAtTheAdmissionWhenTheRuntimeIsAway() {
        workOfTheErasedPerson();
        var sessions = new SessionStores(runtime, mapper);
        long reader = member(workspace, "export-pending-reader");
        long quiet = member(workspace, "export-pending-quiet");
        var owner = persistUser("export-pending-elsewhere");
        var other = createWorkspace("export-elsewhere", "Elsewhere", "export-elsewhere-org", AccountType.ORG, owner);
        long outsider = member(other, "export-pending-outsider");
        long withoutMentor = member(workspace, "export-pending-no-mentor");
        sessions.saidNow(workspace.getId(), reader);
        sessions.saidNothingOfASource(workspace.getId(), quiet);
        sessions.saidNow(other.getId(), outsider);
        long ofReader = readyExport(reader);
        long ofQuiet = readyExport(quiet);
        long ofOutsider = readyExport(outsider);
        long ofNoMentor = readyExport(withoutMentor);

        sessions.pause(true);
        admit();

        assertExpired(ofReader, reader);
        assertExpired(ofQuiet, quiet);
        assertThat(read(ofOutsider, outsider).getStatus()).isEqualTo(AccountExport.Status.READY);
        assertThat(read(ofNoMentor, withoutMentor).getStatus()).isEqualTo(AccountExport.Status.READY);
    }

    private long member(Workspace of, String login) {
        var user = persistUser(login);
        ensureMembership(of, user, Membership.WorkspaceRole.MEMBER);
        return accountId(user);
    }

    /** The erased person worked in this workspace before the Mentors looked. */
    private void workOfTheErasedPerson() {
        var provider = gitProviderRepository.findById(erased.providerId()).orElseThrow();
        var author = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM \"user\" WHERE provider_id=? AND native_id=5622", Long.class, erased.providerId()));
        var project = StoredWorkFixtures.place(jdbc, provider, "team/export", 5622L, "PRIVATE");
        var change = StoredWorkFixtures.work(jdbc, project, true, 1, "Change", null, author, AT);
        connectActivitySource(workspace, provider);
        change.select(
                workspace.getId(), WorkFixtures.active(workspace.getId(), new ItemKind(ItemKind.GITLAB_MERGE_REQUEST)));
    }

    /**
     * The file, or nothing when the export is refused for now. A refusal fails the export. It stays open for a later
     * delivery when nobody answered.
     */
    private String currentExport() {
        long exportId = seedExport(teammate);
        try {
            worker.generate(exportId, teammate);
        } catch (RuntimeException unanswered) {
            assertThat(TransientFailures.isTransient(unanswered)).isTrue();
        }
        var export = read(exportId, teammate);
        if (export.getStatus() == AccountExport.Status.READY) return payload(exportId, teammate);
        assertThat(export.getPayload()).isNull();
        // An open export would refuse the next one.
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            ownerScope.ofJob(teammate);
            exports.deleteById(exportId);
        });
        return "";
    }

    /** The administrator's erasure as the service admits it, without running a step. */
    private UUID admit() {
        UUID request = personData
                .preview(administrator, null, List.of(erased))
                .request()
                .getId();
        personData.requestErasure(request, administrator, true, false);
        assertThat(request(request).getState()).isEqualTo(PersonDataRequest.State.ERASING);
        return request;
    }

    private void fail(UUID request) {
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> Objects.requireNonNull(entities.find(PersonDataRequest.class, request))
                        .fail("TEST"));
    }

    private PersonDataRequest request(UUID request) {
        return personData.get(request).request();
    }

    private UUID delivered(ReviewCheck check, String body, Instant deliveredAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,"
                        + "created_at,delivered_at) VALUES (?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,'ON_WORK','DELIVERED',?,?,?)",
                id,
                check.getWorkspaceId(),
                check.getReviewId(),
                check.getItemId(),
                check.getItemId(),
                check.getWorkspaceId(),
                teammate,
                body,
                Timestamp.from(AT),
                Timestamp.from(deliveredAt));
        jdbc.update(
                "INSERT INTO text_source(id,workspace_id,feedback_id,check_id,person_account_id,ordinal)"
                        + " VALUES(?,?,?,?,?,0)",
                UUID.randomUUID(),
                check.getWorkspaceId(),
                id,
                check.getId(),
                teammate);
        return id;
    }

    private void copy(UUID feedback, String body) {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        """
                WITH sample (id,workspace_id,feedback_id,kind,position,path,body,state,created_at,posted_at) AS (
                 VALUES (CAST(? AS uuid),?,CAST(? AS uuid),'FILE_NOTE',0,'src/Example.java',?,'POSTED',CAST(? AS timestamptz),CAST(? AS timestamptz))
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position,path,body,created_at)
                 SELECT id,workspace_id,feedback_id,kind,position,path,body,created_at FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,posted_at)
                SELECT id,workspace_id,feedback_id,'PRESENT','PRESENT',
                       state,posted_at FROM sample JOIN stored USING(id)
                """,
                        UUID.randomUUID(),
                        workspace.getId(),
                        feedback,
                        body,
                        Timestamp.from(AT),
                        Timestamp.from(AT.plusSeconds(10)));
    }

    private void response(UUID feedback, String comment, Instant at) {
        jdbc.update(
                "INSERT INTO feedback_response(id,workspace_id,feedback_id,resolution,comment,created_at)"
                        + " VALUES (?,?,?,'ADDRESSED',?,?)",
                UUID.randomUUID(),
                workspace.getId(),
                feedback,
                comment,
                Timestamp.from(at));
    }

    private void awaitBlockedBy(int pid, CompletableFuture<?> waiting) {
        Awaitility.await().atMost(20, TimeUnit.SECONDS).until(() -> {
            jdbc.execute("SELECT pg_stat_clear_snapshot()");
            return waiting.isDone()
                    || Boolean.TRUE.equals(jdbc.queryForObject(
                            "SELECT EXISTS (SELECT FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                            Boolean.class,
                            pid));
        });
    }

    private ExportGenerationWorker worker(ExportRunner exportsRunner) {
        return new ExportGenerationWorker(
                exports,
                accountRepository,
                exportsRunner,
                mapper,
                writer,
                new PrivacyJobMetrics(new SimpleMeterRegistry()),
                transactionManager,
                ownerScope);
    }

    private long readyExport(long accountId) {
        long exportId = seedExport(accountId);
        worker.generate(exportId, accountId);
        assertThat(read(exportId, accountId).getStatus()).isEqualTo(AccountExport.Status.READY);
        return exportId;
    }

    /** What the export holds, read in a transaction, as the worker reads it under the owner's fence. */
    private List<FeedbackExportAdapter.Received> received() {
        return Objects.requireNonNull(
                new TransactionTemplate(transactionManager).execute(status -> feedbackExport.received(teammate)));
    }

    private long seedExport(long accountId) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            ownerScope.ofJob(accountId);
            return exports.save(new AccountExport(accountId)).getId();
        }));
    }

    private AccountExport read(long exportId, long accountId) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            ownerScope.ofJob(accountId);
            return exports.findById(exportId).orElseThrow();
        }));
    }

    private String payload(long exportId, long accountId) {
        return new String(Objects.requireNonNull(read(exportId, accountId).getPayload()), StandardCharsets.UTF_8);
    }

    private void assertExpired(long exportId, long accountId) {
        var export = read(exportId, accountId);
        assertThat(export.getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
        assertThat(export.getPayload()).isNull();
    }
}
