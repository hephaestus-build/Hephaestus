package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.actions.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.actions.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.actions.integrations.gitlab.feedback.ScriptedGitLabNotes;
import de.tum.cit.aet.hephaestus.agentruns.adapter.AgentPersonDataCatalog;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackOutcomes;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewSilences;
import de.tum.cit.aet.hephaestus.mentor.spi.SilenceReason;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.reviews.events.BotCommandReceivedEvent;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCompletionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRuntimeRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCompletion;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewUsageSnapshot;
import de.tum.cit.aet.hephaestus.reviews.trace.ReviewTraceService;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedCommentThreads;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGitHub;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.RoleHolder;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class ReviewCommandSettlementIntegrationTest extends AbstractResultAdmissionIntegrationTest {
    @Autowired
    private AccountRepository accounts;

    @Autowired
    private PersonDataService privacy;

    @Autowired
    private ReviewJobCompletionService completion;

    @Autowired
    private ReviewDetailQueryService details;

    @Autowired
    private ReviewTraceService traces;

    @Autowired
    private JsonMapper json;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private MonitoredPullRequestData work;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private CredentialBundleConverter credentials;

    @Autowired
    private ScriptedGitHub github;

    @Autowired
    private ScriptedGitLabNotes gitlab;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    private ReviewTermination termination;

    @Autowired
    private FeedbackRepository feedback;

    @Autowired
    private FeedbackOutcomes outcomes;

    @Autowired
    private ReviewSilences silences;

    @BeforeEach
    void allowReplies() {
        SilentModeRows.turnOff(jdbc);
    }

    @AfterEach
    void restoreSilentMode() {
        SilentModeRows.turnOn(jdbc);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB"})
    void shouldReplyAndCompleteThePublicationWhenTheRequestIsInvalid(IntegrationKind kind) {
        var target = command(kind);
        var event = target.event();
        var item = productItems.require(event.workspaceId(), event.itemId());
        doThrow(new InvalidInputException("private test detail"))
                .when(productItems)
                .pin(eq(item), isNull());

        assertRefused(target, "it could not be started.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB"})
    void shouldReplyAndCompleteThePublicationWhenTheModelIsUnavailable(IntegrationKind kind) {
        var target = command(kind);
        var event = target.event();
        var item = productItems.require(event.workspaceId(), event.itemId());
        var author = new PersonIdentity(event.providerId(), Long.toString(event.authorNativeId()), null);
        var pinned = ItemFixtures.snapshot(item, Map.of("state", "OPEN", "draft", "false"))
                .integration(new WorkspaceConnectionRef(
                        kind, event.workspaceId(), null, Objects.requireNonNull(item.connectionId())))
                .roles(List.of(new RoleHolder(AboutRole.AUTHOR, author, true, false)))
                .build();
        doReturn(pinned).when(productItems).pin(eq(item), nullable(ItemVersion.class));
        when(budget.canRequest(event.workspaceId(), ReviewKind.ITEM, null)).thenReturn(true);
        when(models.models(eq(event.workspaceId()), anyList()))
                .thenReturn(List.of(new BoundModelSlot("review", ModelKind.CHAT, null)));

        assertRefused(
                target,
                "an AI review is not available for this "
                        + (IntegrationKind.GITHUB.equals(kind) ? "pull request" : "merge request")
                        + " now.");
    }

    private enum Change {
        REPOSITORY_NOT_MONITORED,
        CONNECTION_REPLACED
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void shouldNotPostAQueuedReplyWhenTheWorkspaceNoLongerReadsTheWork(Change change) {
        var target = command(IntegrationKind.GITHUB);
        var event = target.event();
        long workspace = event.workspaceId();
        var item = productItems.require(workspace, event.itemId());
        doThrow(new InvalidInputException("private test detail"))
                .when(productItems)
                .pin(eq(item), isNull());
        publish(event);

        switch (change) {
            case REPOSITORY_NOT_MONITORED ->
                assertThat(jdbc.update("DELETE FROM repository_to_monitor WHERE workspace_id = ?", workspace))
                        .isOne();
            case CONNECTION_REPLACED -> {
                var previous = connections
                        .findActive(workspace, IntegrationKind.GITHUB)
                        .orElseThrow();
                ConnectionFixtures.reachState(previous, ConnectionState.DISCONNECTED);
                connections.saveAndFlush(previous);
                var replacement = new Connection(
                        workspace,
                        IntegrationKind.GITHUB,
                        new GitHubAppConfig(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), null));
                ConnectionFixtures.reachState(replacement, ConnectionState.ACTIVE);
                connections.saveAndFlush(replacement);
            }
        }
        ActionTestSupport.drain(executor, jdbc);

        assertThat(target.replies().on(target.thread()))
                .extracting(ScriptedCommentThreads.Comment::id)
                .containsExactly(target.command());
        assertThat(jdbc.queryForMap("""
                        SELECT state, stop_reason, write_started_at IS NOT NULL AS started FROM agent_action
                        WHERE workspace_id = ? AND kind = 'REVIEW_COMMAND_REPLY'
                        """, workspace))
                .containsEntry("state", "CANCELLED")
                .containsEntry("stop_reason", "WITHDRAWN")
                .containsEntry("started", false);
    }

    private long connect(long workspace, IntegrationKind kind, ConnectionConfig config) {
        var connection = new Connection(workspace, kind, config);
        connection.setCredentials(new BearerToken("test-review-command-" + workspace, null), credentials);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return connections.saveAndFlush(connection).getId();
    }

    /**
     * The feedback is still to be sent when the review ends. It is then withheld because its developer chose No AI,
     * which nobody else may learn.
     */
    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB"})
    void shouldAnswerOnceWhenTheFeedbackIsWithheldAfterTheReviewEnded(IntegrationKind kind) {
        var target = command(kind);
        var result = commandedReview(target, ResultOutcome.NOT_MET);
        var piece = transactions.execute(transaction -> feedback.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(target.event().workspaceId())
                .reviewId(result.getReviewId())
                .itemKind("scm.pull_request")
                .itemId(target.event().itemId())
                .developerId(Objects.requireNonNull(target.scenario().account().getId()))
                .destination(FeedbackDestination.ON_WORK)
                .state(FeedbackState.READY)
                .body("Add a focused regression test.")
                .createdAt(Instant.now())
                .build()));

        end(result);
        ActionTestSupport.drain(executor, jdbc);
        assertThat(answers(target)).as("feedback can still follow").isEmpty();

        transactions.executeWithoutResult(transaction ->
                outcomes.update(Objects.requireNonNull(piece), FeedbackState.WITHHELD, FeedbackStopReason.NO_AI, null));
        ActionTestSupport.drain(executor, jdbc);
        assertNothingToPost(target);

        // A later change finds the answer.
        silent(result, SilenceReason.NO_FEEDBACK);
        ActionTestSupport.drain(executor, jdbc);
        assertNothingToPost(target);
    }

    /** A decision on the work does not depend on the personal record. */
    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB"})
    void shouldAnswerOnceWhenTheMentorDecidesToPostNothing(IntegrationKind kind) {
        var target = command(kind);
        var result = commandedReview(target, ResultOutcome.NOT_MET);
        recordPersonalFeedback(result);
        silent(result, SilenceReason.NO_FEEDBACK);
        ActionTestSupport.drain(executor, jdbc);
        assertThat(answers(target)).as("the review has not ended").isEmpty();
        assertThat(records(result)).contains("PERSON:FEEDBACK", "WORK:SILENT");
        end(result);

        for (int report = 0; report < 2; report++) {
            silent(result, SilenceReason.NO_FEEDBACK);
            ActionTestSupport.drain(executor, jdbc);
            assertNothingToPost(target);
            assertThat(records(result)).contains("PERSON:FEEDBACK");
        }
    }

    @ParameterizedTest
    @CsvSource({
        "GITHUB, NOTHING_TO_SAY", "GITHUB, NOT_ENABLED", "GITHUB, NOT_WRITTEN",
        "GITLAB, NOTHING_TO_SAY", "GITLAB, NOT_ENABLED", "GITLAB, NOT_WRITTEN"
    })
    void shouldGiveTheSameAnswerForSilenceSettingsAndWritingFailure(IntegrationKind kind, SilenceReason reason) {
        var target = command(kind);
        var result = commandedReview(target, ResultOutcome.NOT_MET);
        silent(result, reason);
        end(result);
        ActionTestSupport.drain(executor, jdbc);

        assertNothingToPost(target);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB"})
    void shouldAnswerWhenAReviewFoundNothingToSay(IntegrationKind kind) {
        var target = command(kind);

        end(commandedReview(target, ResultOutcome.MET));
        ActionTestSupport.drain(executor, jdbc);

        assertNothingToPost(target);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB"})
    void shouldAnswerWhenWorkCopiesAreOffAndTheWriterDidNotConfirmAnOutcome(IntegrationKind kind) {
        var target = command(kind);
        var result = commandedReview(target, ResultOutcome.NOT_MET);
        PracticeSettingsFixtures.workCopyOff(result.getWorkspaceId());
        jdbc.update(
                "UPDATE review SET feedback_producer = 'LEGACY', sealed_at = now() WHERE workspace_id = ? AND id = ?",
                result.getWorkspaceId(),
                result.getReviewId());
        var now = Instant.now();

        transactions.executeWithoutResult(transaction -> termination.complete(
                result.getWorkspaceId(),
                result.getReviewId(),
                new ReviewCompletion(ReviewStatus.PARTIAL, ReviewStopReason.COMPOSITION_UNCONFIRMED, now, now)));
        ActionTestSupport.drain(executor, jdbc);

        assertNothingToPost(target);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB"})
    void shouldAnswerWhenTheReviewWasCancelled(IntegrationKind kind) {
        var target = command(kind);
        var result = commandedReview(target, ResultOutcome.NOT_MET);
        transactions.executeWithoutResult(
                transaction -> termination.cancel(result.getWorkspaceId(), result.getReviewId()));
        ActionTestSupport.drain(executor, jdbc);
        assertCancelled(target);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB"})
    void shouldAnswerAnotherMembersCommandAfterTheAuthorLeaves(IntegrationKind kind) {
        checkCommandAfterDeparture(kind, false);
    }

    @Test
    void shouldEndTheReviewWhenTheRequesterLeaves() {
        checkCommandAfterDeparture(IntegrationKind.GITHUB, true);
    }

    private void checkCommandAfterDeparture(IntegrationKind kind, boolean requesterLeaves) {
        var target = command(kind);
        var requester = target.scenario();
        var author = data.member(requester.workspace().getId());
        linkIdentity(author, target.event().providerId());
        var authored = new ReviewIntegrationData.Scenario(
                requester.workspace(), author, requester.practice(), requester.item());
        var result = commandedReview(
                new ReplyTarget(authored, target.event(), target.replies(), target.thread(), target.command()),
                ResultOutcome.NOT_MET);
        jdbc.update(
                "UPDATE review SET feedback_producer = 'LEGACY', sealed_at = now(), requested_by_id = ?"
                        + " WHERE workspace_id = ? AND id = ?",
                requester.account().getId(),
                result.getWorkspaceId(),
                result.getReviewId());
        var job = data.activeJob(result, "RUNNING", null);
        long person = Objects.requireNonNull((requesterLeaves ? requester.account() : author).getId());
        var request = erase(person);
        assertThat(jdbc.queryForList("SELECT id FROM review_job WHERE id=?", job))
                .isEmpty();

        long ws = result.getWorkspaceId();
        var id = result.getReviewId();
        ScheduledLocks.free(jdbc, ReviewJobCompletionService.class, "tick");
        completion.tick();
        when(runtime.usage(ws, id)).thenReturn(new ReviewUsageSnapshot(null, false, 0, 0, 0, List.of()));
        var detail = details.detailForRequester(
                ws, id, Objects.requireNonNull(requester.account().getId()));
        assertThat(detail.status()).isEqualTo(ReviewStatus.CANCELLED);
        assertThat(detail.stopReason()).isEqualTo(ReviewStopReason.CANCELLED);
        assertThat(json.writeValueAsString(detail)).doesNotContain("PERSON_DATA_ERASED");
        var trace = traces.forStaff(
                ws, id, Objects.requireNonNull((requesterLeaves ? author : requester.account()).getId()));
        assertThat(json.writeValueAsString(trace)).doesNotContain("PERSON_DATA_ERASED");
        ActionTestSupport.drain(executor, jdbc);
        assertCancelled(target);

        privacy.run(request);
        ActionTestSupport.drain(executor, jdbc);
        assertCancelled(target);
        var owner = PostgreSQLTestContainer.ownerJdbc();
        var recipients = owner.queryForList(
                "SELECT account_id FROM review_feedback WHERE review_id=? AND audience='PERSON'", Long.class, id);
        if (requesterLeaves) assertThat(recipients).containsExactly(author.getId());
        else assertThat(recipients).isEmpty();
        assertThat(owner.queryForList(
                        "SELECT id FROM agent_action WHERE workspace_id=? AND kind='REVIEW_COMMAND_REPLY' AND (subject_account_id IS NOT NULL OR native_recipient IS NOT NULL)",
                        ws))
                .isEmpty();
    }

    private UUID erase(long person) {
        var operator = new Account("Erasure operator");
        operator.setAppRole(Account.AppRole.APP_ADMIN);
        long admin = Objects.requireNonNull(accounts.saveAndFlush(operator).getId());
        var request = privacy.preview(admin, person, List.of()).request().getId();
        privacy.requestErasure(request, admin, false, false);
        privacy.run(request);
        assertThat(privacy.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        return request;
    }

    @Test
    void shouldEndTheReviewWhenTheJobNamesAnUnknownPractice(@Autowired ReviewRuntimeRepository rows) {
        var scenario = data.scenario();
        long person = Objects.requireNonNull(scenario.account().getId());
        var review = data.queuedReviewOfOnePerson(scenario, person);
        long ws = review.getWorkspaceId();
        var id = review.getId();
        jdbc.update(
                "UPDATE review SET origin='REQUEST', requested_by_id=? WHERE workspace_id=? AND id=?", person, ws, id);
        var job = RuntimeJobTestData.updateJobs(jdbc, """
                UPDATE review_job SET status='COMPLETED', completed_at=now(), processing_status='PENDING',
                    admission_attempt=attempt, admission_digest=repeat('a',64),
                    capture='{"nonResults":[{"practiceSlug":"unknown-practice","reason":"EXECUTION_INCOMPLETE"}]}'::jsonb
                WHERE workspace_id=? AND review_id=?
                """, ws, id).getFirst();
        when(runtime.unsettledJobIds(ws, id)).thenAnswer(call -> rows.unsettledJobIds(ws, id));
        erase(person);
        assertThat(jdbc.queryForMap("SELECT status, stop_reason FROM review WHERE workspace_id=? AND id=?", ws, id))
                .containsEntry("status", "FAILED")
                .containsEntry("stop_reason", "EXECUTION_FAILED");
        assertThat(jdbc.queryForList(
                        "SELECT status, reason FROM review_practice WHERE workspace_id=? AND review_id=?", ws, id))
                .hasSize(2)
                .allSatisfy(practice -> assertThat(practice)
                        .containsEntry("status", "WITHHELD")
                        .containsEntry("reason", "EXECUTION_FAILED"));
        assertThat(jdbc.queryForList("SELECT id FROM review_job WHERE id=?", job))
                .isEmpty();
    }

    @Test
    void shouldKeepTheCompletedReviewWhenPreparationRunsAgain(@Autowired AgentPersonDataCatalog catalog) {
        var scenario = data.scenario();
        var result = data.result(scenario, ResultOutcome.MET, Instant.now(), ReviewStatus.RUNNING);
        var job = data.job(result);
        jdbc.update("UPDATE review_job SET processing_status='PENDING' WHERE id=?", job);
        var store = catalog.contributors().stream()
                .filter(entry -> entry.store().equals("review_job"))
                .findFirst()
                .orElseThrow();
        var person = new PersonScope(scenario.account().getId(), List.of(), List.of());
        var selection = store.select(person);
        store.prepareErasure(selection, person);
        var ended = jdbc.queryForMap(
                "SELECT status, completed_at FROM review WHERE workspace_id=? AND id=?",
                result.getWorkspaceId(),
                result.getReviewId());
        assertThat(ended).containsEntry("status", "COMPLETE");
        assertThat(jdbc.queryForObject("SELECT processing_status FROM review_job WHERE id=?", String.class, job))
                .isEqualTo("DONE");
        store.prepareErasure(selection, person);
        assertThat(jdbc.queryForMap(
                        "SELECT status, completed_at FROM review WHERE workspace_id=? AND id=?",
                        result.getWorkspaceId(),
                        result.getReviewId()))
                .isEqualTo(ended);
        transactions.executeWithoutResult(status -> store.erase(selection, person));
        assertThat(jdbc.queryForList("SELECT id FROM review_job WHERE id=?", job))
                .isEmpty();
    }

    private void assertCancelled(ReplyTarget target) {
        assertAnswer(
                target,
                "Hephaestus could not review this " + work(target)
                        + " this time, so it has no new feedback. The review in Hephaestus says why.");
    }

    private static void recordPersonalFeedback(Result result) {
        PostgreSQLTestContainer.ownerJdbc()
                .update("""
                INSERT INTO review_feedback(id, workspace_id, review_id, audience, account_id, state)
                VALUES (gen_random_uuid(), ?, ?, 'PERSON', ?, 'FEEDBACK')
                """, result.getWorkspaceId(), result.getReviewId(), result.getDeveloperId());
    }

    private void silent(Result result, SilenceReason reason) {
        transactions.executeWithoutResult(
                transaction -> silences.onWork(result.getWorkspaceId(), result.getReviewId(), reason));
    }

    /** The application's role reads these rows only for a bound workspace. */
    private static List<@Nullable String> records(Result result) {
        return PostgreSQLTestContainer.ownerJdbc()
                .queryForList(
                        "SELECT audience || ':' || state FROM review_feedback WHERE review_id = ?",
                        String.class,
                        result.getReviewId());
    }

    private static String work(ReplyTarget target) {
        return IntegrationKind.GITHUB.equals(target.event().kind()) ? "pull request" : "merge request";
    }

    private void assertNothingToPost(ReplyTarget target) {
        assertAnswer(
                target,
                "The review of this " + work(target)
                        + " has ended. If you’re the author, you can check for feedback in Hephaestus.");
    }

    private void assertAnswer(ReplyTarget target, String text) {
        // The link is on each answer, and it does not say that feedback exists.
        String link = "[Open this work in Hephaestus](http://localhost:4200/w/"
                + target.scenario().workspace().getWorkspaceSlug() + "/feedback/"
                + target.event().itemId() + ")";
        assertThat(answers(target))
                .singleElement()
                .satisfies(reply -> assertThat(
                                reply.body().lines().filter(line -> !line.isBlank() && !line.startsWith("<!--")))
                        .containsExactly(text, link));
    }

    private static List<ScriptedCommentThreads.Comment> answers(ReplyTarget target) {
        return target.replies().on(target.thread()).stream()
                .filter(comment -> !comment.id().equals(target.command()))
                .toList();
    }

    /** A running review that the command requested, with one recorded observation. */
    private Result commandedReview(ReplyTarget target, ResultOutcome outcome) {
        var result = data.result(target.scenario(), outcome, Instant.now(), ReviewStatus.RUNNING);
        var event = target.event();
        jdbc.update(
                "UPDATE review SET checks = checks || jsonb_build_object('commentAnswer', jsonb_build_object("
                        + "'kind', ?::text, 'commentId', ?::bigint, 'address', ?::text)) WHERE workspace_id = ? AND id = ?",
                event.kind().name(),
                event.commentId(),
                event.replyAddress(),
                event.workspaceId(),
                result.getReviewId());
        return result;
    }

    private void end(Result result) {
        var now = Instant.now();
        transactions.executeWithoutResult(transaction -> termination.complete(
                result.getWorkspaceId(),
                result.getReviewId(),
                new ReviewCompletion(ReviewStatus.COMPLETE, null, now, now)));
    }

    private void assertRefused(ReplyTarget target, String reason) {
        var publication = publish(target.event());
        // The listener queues the reply; the outbox posts it.
        ActionTestSupport.drain(executor, jdbc);

        assertThat(target.replies().on(target.thread()))
                .filteredOn(comment -> !comment.id().equals(target.command()))
                .singleElement()
                .satisfies(reply -> {
                    assertThat(reply.body())
                            .startsWith("Hephaestus did not start a review: " + reason)
                            .doesNotContain("private test detail");
                    assertThat(jdbc.queryForMap("""
                            SELECT state, attempts, readback_ref FROM agent_action
                            WHERE workspace_id = ? AND kind = 'REVIEW_COMMAND_REPLY'
                            """, target.event().workspaceId()))
                            .containsEntry("state", "DONE")
                            .containsEntry("attempts", 1)
                            .containsEntry("readback_ref", reply.id());
                });
        assertThat(publicationStatus(publication)).isEmpty();
        assertThat(reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(
                        target.event().workspaceId(), target.event().itemId()))
                .isEmpty();
    }

    private long linkIdentity(Account account, long providerId) {
        var identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(providerId);
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        identity.setProviderUserKey(Long.toString(nativeId));
        identities.saveAndFlush(identity);
        return nativeId;
    }

    private ReplyTarget command(IntegrationKind kind) {
        var seed = data.scenario();
        var workspace = seed.workspace();
        boolean isGitHub = IntegrationKind.GITHUB.equals(kind);
        var providerType = isGitHub ? IdentityProviderType.GITHUB : IdentityProviderType.GITLAB;
        String origin = isGitHub ? "https://github.com" : ScriptedGitLabNotes.SERVER;
        var provider = providers
                .findByTypeAndServerUrl(providerType, origin)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(providerType, origin)));
        long providerId = Objects.requireNonNull(provider.getId());
        long author = linkIdentity(seed.account(), providerId);

        ConnectionConfig config = isGitHub ? new GitHubPatConfig(null) : new GitLabConfig(origin, author, null);
        long connectionId = connect(workspace.getId(), kind, config);

        var scenario = work.pullRequest(seed, provider, null, connectionId);
        jdbc.update(
                "UPDATE repository_to_monitor SET repository_visibility_confirmed_at=now(), public_observation_at=now(), "
                        + WorkspaceTestFixtures.WITH_CURRENT_ACCESS + " WHERE workspace_id=? AND connection_id=?",
                workspace.getId(),
                connectionId);
        long item = scenario.item().getId();
        String repository = workspace.getAccountLogin() + "/work";
        String discussion = "gid://gitlab/Discussion/" + Long.toHexString(item);
        String address = isGitHub ? repository + "#1" : "gid://gitlab/MergeRequest/" + item + " " + discussion;
        var event = new BotCommandReceivedEvent(kind, workspace.getId(), item, providerId, author, item, address);
        // The reply first reads the thread: a command that is gone gets no answer.
        if (isGitHub) {
            github.personComment(repository, 1, item, "@hephaestus review");
            return new ReplyTarget(
                    scenario, event, github.threads(), ScriptedGitHub.pullRequest(repository, 1), "IC_person_" + item);
        }
        gitlab.personNote("gid://gitlab/MergeRequest/" + item, discussion, item, "@hephaestus review");
        return new ReplyTarget(scenario, event, gitlab.threads(), discussion, "gid://gitlab/DiscussionNote/" + item);
    }

    private UUID publish(BotCommandReceivedEvent event) {
        return Objects.requireNonNull(transactions.execute(transaction -> {
            events.publishEvent(event);
            return Objects.requireNonNull(jdbc.queryForObject(
                    """
                    SELECT id FROM event_publication
                    WHERE event_type=? AND serialized_event::jsonb->>'commentId'=?
                    """, UUID.class, BotCommandReceivedEvent.class.getName(), Long.toString(event.commentId())));
        }));
    }

    private List<@Nullable String> publicationStatus(UUID id) {
        return jdbc.queryForList("SELECT status FROM event_publication WHERE id=?", String.class, id);
    }

    private record ReplyTarget(
            ReviewIntegrationData.Scenario scenario,
            BotCommandReceivedEvent event,
            ScriptedCommentThreads replies,
            String thread,
            String command) {}
}
