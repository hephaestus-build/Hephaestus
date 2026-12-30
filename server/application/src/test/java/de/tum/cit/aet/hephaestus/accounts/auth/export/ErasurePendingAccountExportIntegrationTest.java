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
import de.tum.cit.aet.hephaestus.mentor.adapter.FeedbackExportAdapter;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnRunRows;
import de.tum.cit.aet.hephaestus.mentor.conversation.adapter.ConversationExportAdapter;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.testconfig.EmptyMentorHistory;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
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
@Import(EmptyMentorHistory.class)
class ErasurePendingAccountExportIntegrationTest extends AbstractWorkspaceIntegrationTest {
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
    private ConversationExportAdapter conversations;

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

        var copying = modelFixtures.work(workspace, "export-pending-practice", "scm.pull_request", 56_221L);
        // The review's evidence copied the erased developer's data, so the erasure selects its results and feedback.
        jdbc.update(
                "INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload)"
                        + " VALUES (?,?,?,'ERASED',CAST(? AS jsonb))",
                UUID.randomUUID(),
                workspace.getId(),
                copying.job().getId(),
                mapper.writeValueAsString(Map.of(
                        "identities",
                        List.of(new PersonCopyIdentity("GITLAB", provider.getServerUrl(), "5622", null)),
                        "repositories",
                        List.of())));
        var copyingResult = modelFixtures.result(copying, teammate, "Derived result");
        // Admission records the people that a copying result's receipt names as the result's own copied identities.
        modelFixtures.copied(copyingResult, new PersonCopyIdentity("GITLAB", provider.getServerUrl(), "5622", null));
        derived = delivered(copyingResult, DERIVED, AT);
        copy(derived, PIECE);
        response(derived, RESPONSE, AT.plusSeconds(20));

        var unrelated = modelFixtures.work(workspace, "export-pending-own", "scm.pull_request", 56_222L);
        own = delivered(modelFixtures.result(unrelated, teammate, "Own result"), OWN, AT.plusSeconds(1));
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

    /** The trigger also fences the owner of a conversation whose turn a frozen conversation receipt names. */
    @Test
    void shouldExpireTheReadyExportOfTheConversationThatAFrozenReceiptNames() {
        var viewer = persistUser("export-pending-viewer");
        long viewerAccount = accountId(viewer);
        UUID conversation = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO conversation(id,workspace_id,account_id,created_at,last_activity_at) VALUES (?,?,?,?,?)",
                conversation,
                workspace.getId(),
                viewerAccount,
                Timestamp.from(AT),
                Timestamp.from(AT));
        UUID turn = UUID.randomUUID();
        UUID run = UUID.randomUUID();
        jdbc.update(ConversationTurnRunRows.insert(run, workspace.getId(), conversation, "DONE", 1));
        jdbc.update(
                "INSERT INTO conversation_turn(id,workspace_id,conversation_id,account_id,request_id,status,surface,"
                        + "attempt,run_id,created_at,finished_at) VALUES (?,?,?,?,?,'DONE','APP',1,?,?,?)",
                turn,
                workspace.getId(),
                conversation,
                viewerAccount,
                "request-" + turn,
                run,
                Timestamp.from(AT),
                Timestamp.from(AT));
        jdbc.update(
                "INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,body,chat_state,conversation_turn_id,"
                        + "created_at) VALUES (?,?,?,'CHAT_TURN',1,NULL,'PLANNED',?,?)",
                UUID.randomUUID(),
                workspace.getId(),
                derived,
                turn,
                Timestamp.from(AT));
        long ready = readyExport(viewerAccount);

        admit();

        assertExpired(ready, viewerAccount);
    }

    /**
     * An answer that showed the frozen feedback repeats its words, so a new export during a stopped erasure leaves the
     * answer out, as the erasure's redaction will. The teammate's other messages stay.
     */
    @Test
    void shouldLeaveOutTheAnswerThatShowedFrozenFeedbackWhileTheErasureIsActive() {
        UUID conversation = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO conversation(id,workspace_id,account_id,created_at,last_activity_at) VALUES (?,?,?,?,?)",
                conversation,
                workspace.getId(),
                teammate,
                Timestamp.from(AT),
                Timestamp.from(AT));
        UUID turn = UUID.randomUUID();
        UUID run = UUID.randomUUID();
        jdbc.update(ConversationTurnRunRows.insert(run, workspace.getId(), conversation, "DONE", 1));
        jdbc.update(
                "INSERT INTO conversation_turn(id,workspace_id,conversation_id,account_id,request_id,status,surface,"
                        + "attempt,run_id,created_at,finished_at) VALUES (?,?,?,?,?,'DONE','APP',1,?,?,?)",
                turn,
                workspace.getId(),
                conversation,
                teammate,
                "request-" + turn,
                run,
                Timestamp.from(AT),
                Timestamp.from(AT));
        message(conversation, turn, 1, "USER", "How do I pin my images?");
        UUID answer = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,turn_id,seq,kind,surface,text,
                    payload,created_at)
                VALUES (?,?,?,?,?,2,'ANSWER','APP',?,
                    jsonb_build_object('type','message','id','pi-' || ?,'message',jsonb_build_object(
                        'role','assistant','content',jsonb_build_array(
                            jsonb_build_object('type','text','text',?),
                            jsonb_build_object('type','toolCall','id','call-' || ?,'name','show_feedback',
                                'arguments',jsonb_build_object('feedbackId',?,'text',?))))),?)
                """,
                answer,
                workspace.getId(),
                conversation,
                teammate,
                turn,
                DERIVED,
                answer.toString(),
                DERIVED,
                answer.toString(),
                derived.toString(),
                DERIVED,
                Timestamp.from(AT.plusSeconds(2)));
        jdbc.update(
                "INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,body,chat_state,conversation_turn_id,"
                        + "conversation_entry_id,created_at,chat_posted_at) VALUES (?,?,?,'CHAT_TURN',1,NULL,'POSTED',?,?,?,?)",
                UUID.randomUUID(),
                workspace.getId(),
                derived,
                turn,
                answer,
                Timestamp.from(AT),
                Timestamp.from(AT));
        // A turn has one question (ux_conversation_turn_stimulus), so the next message waits for no turn.
        message(conversation, null, 3, "USER", "Thanks.");
        UUID request = admit();
        assertThat(request(request).getSelectionsJson())
                .as("the erasure froze the answer that showed the feedback")
                .contains(answer.toString());
        fail(request);

        assertThat(conversations.messages(teammate))
                .extracting(ConversationExportAdapter.Message::text)
                .containsExactly("How do I pin my images?", "Thanks.");
        long fresh = readyExport(teammate);
        assertThat(payload(fresh, teammate)).contains("Thanks.").doesNotContain(DERIVED, PIECE);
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

    private void message(UUID conversation, @Nullable UUID turn, int seq, String kind, String text) {
        jdbc.update(
                "INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,turn_id,seq,kind,surface,text,"
                        + "created_at) VALUES (?,?,?,?,?,?,?,'APP',?,?)",
                UUID.randomUUID(),
                workspace.getId(),
                conversation,
                teammate,
                turn,
                seq,
                kind,
                text,
                Timestamp.from(AT.plusSeconds(seq)));
    }

    private UUID delivered(Result result, String body, Instant deliveredAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,"
                        + "created_at,delivered_at) VALUES (?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,'ON_WORK','DELIVERED',?,?,?)",
                id,
                result.getWorkspaceId(),
                result.getReviewId(),
                result.getItemId(),
                result.getItemId(),
                result.getWorkspaceId(),
                teammate,
                body,
                Timestamp.from(AT),
                Timestamp.from(deliveredAt));
        jdbc.update(
                "INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)"
                        + " VALUES(?,?,?,?,?,0)",
                UUID.randomUUID(),
                result.getWorkspaceId(),
                id,
                result.getId(),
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
