package de.tum.cit.aet.hephaestus.mentor.conversation.host;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptKeyFixtures;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptSigningKey;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.attempt.SandboxJwt;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunLease;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunsFixtures;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.SandboxOwnerFixtures;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.context.providers.conversation.DeliveredFeedbackContentSource;
import de.tum.cit.aet.hephaestus.mentor.context.providers.conversation.PreparedConversationFeedbackContentSource;
import de.tum.cit.aet.hephaestus.mentor.context.providers.conversation.ResultHistoryContentSource;
import de.tum.cit.aet.hephaestus.mentor.context.providers.conversation.ReviewAttemptsContentSource;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSearch;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.sandbox.TurnAttempt;
import de.tum.cit.aet.hephaestus.mentor.conversation.sandbox.TurnContextLoads;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationTurnAccess;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnStarts;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.TurnRunsAdapter;
import de.tum.cit.aet.hephaestus.mentor.settings.FeedbackSettingsFixtures;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackPersonalContextGrant;
import de.tum.cit.aet.hephaestus.mentor.slack.preferences.SlackPersonalContextService;
import de.tum.cit.aet.hephaestus.mentor.slack.preferences.SlackUserPreferencesService;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationClaims;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLookupData;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest.Access;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.context.IssueDetailSource;
import de.tum.cit.aet.hephaestus.work.scm.context.MergeReadinessContentSource;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

class SlackTurnDocumentsIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String MARKER = "personal-context-42b7";
    private static final String PREPARED = "prepared-feedback-b39a";
    private static final String WORK = "Reviewed work";
    private static final String ASK = "What should I do next?";

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private MeterRegistry metrics;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private SlackPersonalContextService personalContext;

    @Autowired
    private SlackUserPreferencesService slackPreferences;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewLookupData lookup;

    @Autowired
    private ItemRepository items;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JsonMapper json;

    private final String team = "TDOCS" + System.nanoTime();
    private final UUID feedbackId = UUID.randomUUID();
    private final UUID preparedId = UUID.randomUUID();
    private final Set<String> details = new LinkedHashSet<>();
    private ReviewIntegrationData.Scenario reviewedWork;
    private Result reviewed;
    private UUID resultId;
    private Conversation main;
    private ConversationTurnContexts contexts;
    private long workspace;
    private long account;

    @BeforeEach
    void seedHistory() {
        var scenario = data.scenario();
        workspace = scenario.workspace().getId();
        account = Objects.requireNonNull(scenario.account().getId());
        var ref = lookup.work(scenario.workspace(), IdentityProviderType.GITHUB, true);
        long initial = Objects.requireNonNull(scenario.item().getSourceId());
        details.add(MergeReadinessContentSource.resourceOf(initial));
        details.add(ReviewAttemptsContentSource.resourceOf(scenario.item().getKind(), initial));
        long pull = Objects.requireNonNull(ref.sourceId());
        details.add(MergeReadinessContentSource.resourceOf(pull));
        details.add(IssueDetailSource.resourceOf(pull));
        details.add(ReviewAttemptsContentSource.resourceOf(ref.kind(), pull));
        reviewedWork = new ReviewIntegrationData.Scenario(
                scenario.workspace(),
                scenario.account(),
                scenario.practice(),
                items.findByIdAndWorkspaceId(ref.itemId(), workspace).orElseThrow());
        Instant at = Instant.now().minusSeconds(60);
        reviewed = review(reviewedWork, at);
        resultId = reviewed.getId();
        jdbc.update(
                "INSERT INTO"
                        + " feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,delivered_at)"
                        + " VALUES(?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,'PRACTICE_PAGE','DELIVERED',?,?,?)",
                feedbackId,
                workspace,
                reviewed.getReviewId(),
                reviewed.getItemId(),
                reviewed.getItemId(),
                workspace,
                account,
                MARKER,
                Timestamp.from(at),
                Timestamp.from(at));
        jdbc.update(
                "INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)"
                        + " VALUES(?,?,?,?,?,0)",
                FeedbackIds.basis(feedbackId, resultId, null),
                workspace,
                feedbackId,
                resultId,
                account);
        prepare(preparedId, reviewed, PREPARED, at);
        details.add(DeliveredFeedbackContentSource.resourceOf(feedbackId));
        details.add(DeliveredFeedbackContentSource.resourceOf(preparedId));
        details.add(ResultHistoryContentSource.resourceOf(resultId));
        ConversationTurnFixtures.connectSlack(beans, scenario.workspace(), account, team);
        main = conversations.findOrCreateMain(workspace, account);
        contexts = ConversationTurnFixtures.contexts(beans);
    }

    private Result review(ReviewIntegrationData.Scenario work, Instant at) {
        var result = data.result(work, ResultOutcome.NOT_MET, at, at, MARKER);
        data.digestQuotes(result);
        UUID job = data.job(result);
        var detail = json.createObjectNode();
        detail.set("custody", json.valueToTree(new HistoryCustody(true, false, List.of(), List.of(), List.of(job))));
        // Only capture writes custody receipts. Keep the guard on for every other write.
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update(
                    "UPDATE review_item SET job_id=?,detail=coalesce(detail,'{}'::jsonb)||CAST(? AS jsonb) WHERE workspace_id=? AND"
                            + " (workspace_id,review_id,practice_id,item_id)=(SELECT workspace_id,review_id,practice_id,item_id FROM result WHERE id=?)",
                    job,
                    detail.toString(),
                    workspace,
                    result.getId());
        });
        return result;
    }

    /** A piece of conversation feedback on this result that waits for a conversation, with its planned copy. */
    private void prepare(UUID id, Result result, String body, Instant at) {
        prepareWithoutSource(id, result, body, at);
        jdbc.update(
                "INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)"
                        + " VALUES(?,?,?,?,?,0)",
                FeedbackIds.basis(id, result.getId(), null),
                workspace,
                id,
                result.getId(),
                account);
        var copy = FeedbackIds.copy(id, FeedbackCopyKind.CHAT_TURN, 0);
        jdbc.update(
                "INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,chat_state,chat_write_key,created_at)"
                        + " VALUES(?,?,?,'CHAT_TURN',0,'PLANNED',?,?)",
                copy,
                workspace,
                id,
                copy.toString(),
                Timestamp.from(at));
    }

    private void prepareWithoutSource(UUID id, Result result, String body, Instant at) {
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at)"
                        + " VALUES(?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,'CONVERSATION','READY',?,?)",
                id,
                workspace,
                result.getReviewId(),
                result.getItemId(),
                result.getItemId(),
                workspace,
                account,
                body,
                Timestamp.from(at));
    }

    @Test
    void shouldUseOnlyWorkspaceDocumentsWithoutAGrant() throws IOException {
        assertFolder(slack(team, "D1", "1.0"), Access.WORKSPACE);
    }

    // No source yet projects just confirmed goals, agreements, decisions, requests or answer preferences.
    @Test
    void shouldKeepWorkAndPracticeFeedbackOutOfTheWholeGrantedTurn() throws IOException {
        grant();
        var turn = slack(team, "D1", "1.0");
        assertFolder(turn, Access.GRANTED);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRefuseResultAndProblemLinksAndFeedbackClaimsBeforeReadingThem(boolean granted) {
        if (granted) grant();
        var turn = slack(team, "D1", "1.0");
        var assessments = mock(AssessmentPort.class);
        var feedback = mock(ConversationClaims.class);
        var guarded = ConversationTurnFixtures.contexts(beans, assessments, feedback);
        assertThat(guarded.admitsResult(turn, resultId)).isFalse();
        assertThat(guarded.admitsProblem(turn, UUID.randomUUID())).isFalse();
        assertThat(guarded.showFeedback(turn, preparedId)).isFalse();
        verifyNoInteractions(assessments, feedback);
    }

    @Test
    void shouldUseOnlyWorkspaceDocumentsWhileARevocationHoldsTheGrant() throws Exception {
        grant();
        var turn = slack(team, "D1", "1.0");
        var writer = HeldTransaction.holdIn(transactions, jdbc, () -> personalContext.revoke(workspace, account));
        var read = CompletableFuture.supplyAsync(() -> contexts.context(turn));
        writer.commitAfter(read, () -> assertThat(read).isDone());
        var prepared = read.get();
        assertThat(prepared.access()).isEqualTo(Access.WORKSPACE);
        assertArchive(prepared.context(), documents(prepared.context()));
    }

    @Test
    void shouldWithholdAGrantedArchiveWhenTheGrantEndsBeforeHandoff() {
        grant();
        var turn = slack(team, "D1", "1.0");
        var prepared = contexts.context(turn);

        personalContext.revoke(workspace, account);

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> contexts.bindSources(turn, prepared)))
                .isInstanceOfSatisfying(
                        ErrorResponseException.class,
                        refused -> assertThat(refused.getStatusCode().value()).isEqualTo(503));
    }

    @Test
    void shouldStopReadingPersonalDocumentsWhenTheGrantEnds() throws IOException {
        grant();
        var first = slack(team, "D1", "1.0");
        assertFolder(first, Access.GRANTED);
        personalContext.revoke(workspace, account);
        assertThat(contexts.document(first, DeliveredFeedbackContentSource.resourceOf(feedbackId)))
                .isEmpty();
        turns.end(
                workspace,
                first.turnId(),
                first.attempt(),
                first.runId(),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(
                                ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), ASK),
                                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Done.")),
                        null,
                        null));
        // Revocation changes the next turn's access even while both levels serve the same files.
        assertFolder(slack(team, "D1", "2.0"), Access.WORKSPACE);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepPersonalDocumentsInTheAppRegardlessOfTheGrant(boolean granted) throws IOException {
        if (granted) grant();
        assertPersonal(attempt(ConversationTurnStarts.askAndStart(beans, metrics, workspace, main.getId(), ASK)));
    }

    /** Sending that is active again releases no piece from before the pause, in the context as in the claim. */
    @Test
    void shouldUsePreparedFeedbackOnlyFromReviewsAfterTheLastPause() throws IOException {
        var turn = attempt(ConversationTurnStarts.askAndStart(beans, metrics, workspace, main.getId(), ASK));
        assertPrepared(turn, PREPARED);

        FeedbackSettingsFixtures.pause(workspace);

        assertPrepared(turn);
        assertThat(contexts.showFeedback(turn, preparedId)).isFalse();

        FeedbackSettingsFixtures.pauses(workspace, 1);

        assertPrepared(turn);
        assertThat(contexts.showFeedback(turn, preparedId)).isFalse();

        // The next review of the same work replaces the result.
        data.end(reviewed, Instant.now());
        var later = review(reviewedWork, Instant.now());
        jdbc.update(
                "UPDATE review SET rollout_revision=1 WHERE workspace_id=? AND id=?", workspace, later.getReviewId());
        var laterId = UUID.randomUUID();
        prepare(laterId, later, "A later piece", Instant.now());

        assertPrepared(turn, "A later piece");
        assertThat(contexts.showFeedback(turn, laterId)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "UPDATE practice SET state='STOPPED',stopped_at=now() WHERE workspace_id=?",
                "UPDATE practice SET feedback_mode='OFF' WHERE workspace_id=?",
                "UPDATE practice SET feedback_mode='ON_REQUEST' WHERE workspace_id=?",
                "UPDATE issue SET title='Another title' WHERE id IN (SELECT source_id FROM item WHERE workspace_id=?)"
            })
    void shouldGiveAPieceInTheContextTheAnswerOfItsClaim(String change) throws IOException {
        var turn = attempt(ConversationTurnStarts.askAndStart(beans, metrics, workspace, main.getId(), ASK));
        assertPrepared(turn, PREPARED);

        jdbc.update(change, workspace);

        assertPrepared(turn);
        assertThat(contexts.showFeedback(turn, preparedId)).isFalse();
        assertThat(jdbc.queryForObject(
                        "SELECT state FROM feedback WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace,
                        preparedId))
                .as("the piece itself still waits")
                .isEqualTo("READY");
    }

    @Test
    void shouldReadPastNewerPiecesThatNoClaimWouldGet() throws IOException {
        var result = review(data.onOtherWork(reviewedWork), Instant.now());
        for (int i = 0; i < 13; i++) prepareWithoutSource(UUID.randomUUID(), result, "No source", Instant.now());

        assertPrepared(
                attempt(ConversationTurnStarts.askAndStart(beans, metrics, workspace, main.getId(), ASK)), PREPARED);
    }

    /** The turn's file of prepared feedback holds exactly these pieces and counts no other. */
    private void assertPrepared(TurnAttempt turn, String... bodies) throws IOException {
        var file = json.readTree(Objects.requireNonNull(
                documents(contexts.context(turn).context()).get(PreparedConversationFeedbackContentSource.OUTPUT_KEY)));
        assertThat(file.path("preparedConversationFeedback"))
                .extracting(row -> row.path("body").asString())
                .containsExactly(bodies);
        assertThat(file.path("waiting").asInt()).isEqualTo(bodies.length);
    }

    @Test
    void shouldOfferRepositoryLoadsOnlyToADeveloperWhoHasARepository() throws IOException {
        var turn = attempt(ConversationTurnStarts.askAndStart(beans, metrics, workspace, main.getId(), ASK));

        var without = contexts.context(turn).context();
        assertThat(without.loadContext()).isFalse();
        assertThat(without.situation()).doesNotContain("Repositories you can load");
        assertThat(documents(without).get("INDEX.md")).doesNotContain("load_context");

        try (TurnContextLoads folder = spy(ConversationTurnFixtures.folder(beans))) {
            String repositories = "Repositories you can load now: `repos/github.com/acme/api`.";
            doReturn(repositories).when(folder).situation(turn);
            var with = ConversationTurnFixtures.contexts(beans, folder)
                    .context(turn)
                    .context();
            assertThat(with.loadContext()).isTrue();
            assertThat(with.situation()).contains(repositories);
            assertThat(documents(with).get("INDEX.md")).contains("load_context");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"C1", "G1", "D2"})
    void shouldRefuseAGrantOutsideTheBoundDirectMessage(String channel) throws IOException {
        grant();
        assertFolder(slack(team, channel, "1.0"), Access.WORKSPACE);
    }

    @Test
    void shouldRefuseAGrantForAnotherTeam() throws IOException {
        grant();
        assertFolder(slack("TOTHER", "D1", "1.0"), Access.WORKSPACE);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldGiveSlackAFreshSandboxAndRefuseRepositoryLoads(boolean granted) {
        if (granted) grant();
        var sandboxes = SandboxOwnerFixtures.owner(
                beans,
                new AttemptTokenIssuer(AttemptKeyFixtures.keyring(AttemptSigningKey.generate())),
                AgentRunsFixtures.withoutTurnCap(beans));
        var held = ConversationTurnFixtures.turns(beans, sandboxes);
        var kind = new TurnSandboxRunKind(
                ConversationTurnStarts.admitting(beans, metrics),
                beans.getBean(TurnRunsAdapter.class),
                beans.getBean(AgentRuns.class),
                held,
                contexts,
                beans.getBean(ConversationTurnAccess.class),
                turns,
                beans.getBean(ConversationTurnCompletion.class),
                json,
                metrics);
        turns.submit(
                workspace,
                main.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP,
                        "Earlier question",
                        UUID.randomUUID().toString(),
                        null,
                        null));
        var app = claim(sandboxes, kind);
        assertThat(kind.context(app).path("linkFeedback").asBoolean()).isTrue();
        transactions.executeWithoutResult(status -> kind.end(app, SandboxRunKind.Outcome.COMPLETED));

        submitSlack(team, "D1", "1.0");
        // Even scratch files outside the extracted folder belong to the previous physical sandbox.
        assertThat(lease(sandboxes, kind, app.sandbox())).isEmpty();
        assertThat(sandboxes.isLive(app.sandbox())).isFalse();
        var run = claim(sandboxes, kind);
        assertThat(run.sandbox().id()).isNotEqualTo(app.sandbox().id());
        // The chart test checks this template's exact mounts and volumes.
        assertThat(run.sandbox().kind()).isEqualTo(AgentSandboxKind.CONVERSATION);
        var served = kind.context(run);
        assertThat(served.path("situation").asString())
                .contains("In Slack, the folder holds only the workspace's practice catalog and name.")
                .doesNotContain("Personal context is");
        assertThat(served.path("loadContext").asBoolean()).isFalse();
        assertThat(served.path("linkFeedback").asBoolean()).isFalse();
        try (TurnContextLoads folder = ConversationTurnFixtures.folder(beans)) {
            var controller = new TurnContextController(contexts, held, folder, mock(AgentRunAuthority.class));
            var request = new TurnContextController.LoadRequest("repos/github.com/acme/project");
            assertThatThrownBy(() -> controller
                            .load(run, request, new MockHttpServletResponse())
                            .getCallable()
                            .call())
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            refused ->
                                    assertThat(refused.getStatusCode().value()).isEqualTo(404));
        }

        transactions.executeWithoutResult(status -> kind.end(run, SandboxRunKind.Outcome.HANDED_ON));
        assertThat(lease(sandboxes, kind, run.sandbox())).isEmpty();
        assertThat(sandboxes.isLive(run.sandbox())).isFalse();
        var retry = claim(sandboxes, kind);
        assertThat(retry.fence().runId()).isEqualTo(run.fence().runId());
        assertThat(retry.sandbox().id()).isNotEqualTo(run.sandbox().id());
    }

    private SandboxRun claim(AgentSandboxes sandboxes, TurnSandboxRunKind kind) {
        var ensured = sandboxes.ensure(workspace, TurnRunsAdapter.subject(main.getId()), AgentSandboxKind.CONVERSATION);
        var sandbox = sandboxes
                .authenticate(
                        new SandboxJwt(
                                ensured.id(),
                                workspace,
                                ensured.subjectKey(),
                                "test",
                                Instant.now().plusSeconds(300)),
                        "127.0.0.1")
                .sandbox()
                .orElseThrow();
        var lease = lease(sandboxes, kind, sandbox).orElseThrow();
        return new SandboxRun(sandbox, lease.fence(), lease.kind(), lease.attempt());
    }

    private Optional<AgentRunLease> lease(
            AgentSandboxes sandboxes, TurnSandboxRunKind kind, AgentSandboxes.LiveSandbox sandbox) {
        return sandboxes.lease(
                sandbox,
                Set.of(AgentRunKind.TURN),
                () -> kind.beforeWrite(sandbox),
                claimed -> kind.claimed(sandbox, claimed));
    }

    private void grant() {
        personalContext.grant(
                workspace,
                account,
                SlackPersonalContextGrant.TERMS_VERSION,
                slackPreferences.listForAccount(account).workspaces().stream()
                        .filter(entry -> entry.slackTeamId().equals(team))
                        .findFirst()
                        .orElseThrow()
                        .bindingRevision());
    }

    private void submitSlack(String teamId, String channel, String ts) {
        turns.submit(
                workspace,
                main.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.SLACK, ASK, "slack:" + teamId + ":" + channel + ":" + ts, ts, null));
    }

    private TurnAttempt slack(String teamId, String channel, String ts) {
        submitSlack(teamId, channel, ts);
        return attempt(ConversationTurnStarts.start(
                        beans, ConversationTurnStarts.admitting(beans, metrics), workspace, main.getId())
                .orElseThrow()
                .turn());
    }

    private TurnAttempt attempt(ConversationTurn turn) {
        return new TurnAttempt(
                turn.getId(),
                workspace,
                account,
                main.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()));
    }

    private void assertFolder(TurnAttempt turn, Access expectedAccess) throws IOException {
        var prepared = contexts.context(turn);
        assertThat(prepared.access()).isEqualTo(expectedAccess);
        var context = prepared.context();
        var files = documents(context);
        var resources = new LinkedHashSet<>(details);
        files.forEach((name, text) -> {
            if (name.endsWith(".json")) {
                json.readTree(text).findValues("resource").forEach(value -> resources.add(value.asString()));
            }
        });
        var fetched = new LinkedHashMap<String, String>();
        for (String path : resources) {
            contexts.document(turn, path).ifPresent(item -> fetched.put(path, item.document()));
        }
        var hits = contexts.search(
                turn, new ConversationSearch.SearchQuery(null, ConversationSearch.SearchScope.ALL, null, null, 50));
        var input =
                json.writeValueAsString(Map.of("context", context, "files", files, "fetched", fetched, "hits", hits));
        assertThat(input)
                .doesNotContain(
                        MARKER,
                        PREPARED,
                        WORK,
                        "UDEVELOPER",
                        resultId.toString(),
                        feedbackId.toString(),
                        preparedId.toString());
        assertThat(fetched).isEmpty();
        assertArchive(context, files);
    }

    private void assertArchive(ConversationTurnContexts.Context context, Map<String, String> files) {
        assertThat(files)
                .containsOnlyKeys(
                        "INDEX.md",
                        "FIELDS.md",
                        "inputs/context/practice_catalog.json",
                        "inputs/context/workspace.json");
        assertThat(context.loadContext()).isFalse();
        assertThat(context.linkFeedback()).isFalse();
        assertThat(files.get("INDEX.md"))
                .contains("inputs/context/practice_catalog.json", "inputs/context/workspace.json")
                .doesNotContain(
                        "load_context",
                        "repos/",
                        "review_attempts",
                        "results_history",
                        "delivered_feedback",
                        "merge_readiness",
                        "issue/",
                        "reviews they owe");
        assertThat(json.readTree(Objects.requireNonNull(files.get("inputs/context/practice_catalog.json")))
                        .path("practices")
                        .isArray())
                .isTrue();
        var description = json.readTree(Objects.requireNonNull(files.get("inputs/context/workspace.json")));
        assertThat(description.propertyNames()).containsExactly("workspace");
        assertThat(description.path("workspace").propertyNames()).containsExactlyInAnyOrder("slug", "displayName");
        assertThat(context.situation())
                .doesNotContain("Their accounts:", "S5 developer", "UDEVELOPER", "Personal context is")
                .contains(
                        "Start with `read INDEX.md`",
                        "Calendar in ",
                        "In Slack, the folder holds only the workspace's practice catalog and name.");
    }

    private void assertPersonal(TurnAttempt turn) throws IOException {
        var context = contexts.context(turn).context();
        var files = documents(context);
        assertThat(files.get(DeliveredFeedbackContentSource.OUTPUT_KEY)).contains(MARKER);
        assertThat(files.get(ResultHistoryContentSource.OUTPUT_KEY)).contains(MARKER);
        assertThat(files.get(PreparedConversationFeedbackContentSource.OUTPUT_KEY))
                .contains(PREPARED);
        assertThat(context.linkFeedback()).isTrue();
        assertThat(files.get("INDEX.md")).contains("inputs/context/results_history/");
        assertThat(contexts.admitsResult(turn, resultId)).isTrue();
        assertThat(contexts.document(turn, DeliveredFeedbackContentSource.resourceOf(feedbackId))
                        .orElseThrow()
                        .document())
                .contains(MARKER);
    }

    private static Map<String, String> documents(ConversationTurnContexts.Context context) throws IOException {
        Map<String, String> files = new LinkedHashMap<>();
        try (var tar = new TarArchiveInputStream(
                new ByteArrayInputStream(Base64.getDecoder().decode(context.documents())))) {
            TarArchiveEntry entry;
            while ((entry = tar.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                assertThat(entry.isFile()).isTrue();
                assertThat(files.put(entry.getName(), new String(tar.readAllBytes(), StandardCharsets.UTF_8)))
                        .isNull();
            }
        }
        return files;
    }
}
