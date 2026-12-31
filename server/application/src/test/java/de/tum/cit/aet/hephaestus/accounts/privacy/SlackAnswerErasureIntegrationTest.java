package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService.CopyHandler;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService.ListedCopy;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredPeople;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RunningActions;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.actions.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.actions.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.actions.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.actions.action.ActionResult;
import de.tum.cit.aet.hephaestus.actions.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.actions.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.actions.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationSlackReplies;
import de.tum.cit.aet.hephaestus.mentoring.feedback.ConversationFeedbackRows;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackCopyLocations;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackPostTestSupport;
import de.tum.cit.aet.hephaestus.reviews.adapter.PracticesWorkspacePurgeAdapter;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRetentionService;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * What a person's erasure does with Hephaestus's answers in Slack. Hephaestus deletes each answer that Slack confirmed
 * and waits for Slack's reply. It lists an answer that Slack did not confirm, and the erasure waits for an
 * administrator to resolve it: all removed, or at least one not confirmed gone. A person's answers have a location from
 * the end of their send, and the upgrade gave the answers of earlier releases one. A feedback copy of an earlier
 * release names the answer that showed the feedback, also in a teammate's DM.
 */
class SlackAnswerErasureIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String WORDS = "Pin the base image by digest in the release workflow.";
    private static final String TEAM = "T0CLAIMED";
    private static final String CHANNEL = "D0CLAIMED";
    private static final AtomicLong SLACK_TS = new AtomicLong();

    @Autowired
    private FeedbackCopyLocations locations;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private AccountDeletionAdmission deletions;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WebTestClient client;

    @Autowired
    private PracticesWorkspacePurgeAdapter practicesPurge;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    private PersonDataReplyDeletions replyDeletions;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private ResultRetentionService retention;

    /** Slack's next answers to the deletes of Hephaestus's own replies; "deleted" when none is left. */
    private final Deque<SlackReplyDeletion.Outcome> slack = new ArrayDeque<>();

    /** The locators that the deletes reached, in order. */
    private final List<String> deleted = new CopyOnWriteArrayList<>();

    private Workspace workspace;
    private long developer;
    private long administrator;

    @BeforeEach
    void setUpDeveloper() {
        User owner = persistUser("unconfirmed-copy-owner");
        workspace = createWorkspace("unconfirmed-copy", "Hephaestus", "unconfirmed-copy-org", AccountType.ORG, owner);
        User user = persistUser("unconfirmed-copy-developer");
        ensureMembership(workspace, user, Membership.WorkspaceRole.MEMBER);
        developer = accountId(user);
        administrator =
                Objects.requireNonNull(persistInstanceAdmin("Administrator").getId());
    }

    /** Slack did not confirm the post: the reply, if Slack has it, is the first one after the question. */
    @Test
    void shouldListASlackReplyThatSlackDidNotConfirmAndEraseOnlyAfterItsRemoval() {
        Asked asked = unconfirmed();

        var preview = personData.preview(administrator, developer, List.of());
        assertThat(preview.externalDeliveries())
                .containsExactly(new ExternalDelivery(
                        workspace.getId(),
                        "slack:" + TEAM + "/" + CHANNEL + "?after=" + asked.slackTs() + "&question="
                                + asked.question()));
        UUID request = preview.request().getId();
        assertThatThrownBy(() -> personData.requestErasure(request, administrator, false, false))
                .isInstanceOf(ResponseStatusException.class);
        personData.requestErasure(request, administrator, true, false);
        personData.run(request);

        assertComplete(request);
    }

    /**
     * #5447 C1 rows 1, 2 and 17: a delivered Slack reply showed the feedback. The erasure needs no resolution for it:
     * it deletes the reply through the outbox, waits for Slack's answer, and completes. The delete is the wish on the
     * action of the reply. It names no account or recipient, so the erasure leaves it alone, and a second pass asks for
     * nothing new.
     */
    @Test
    void shouldDeleteAListedReplyBeforeTheErasureCompletes() {
        Asked asked = delivered();

        var preview = personData.preview(administrator, developer, List.of());
        assertThat(preview.externalDeliveries()).isEmpty();
        assertThat(preview.copies())
                .containsExactly(
                        new ListedCopy(workspace.getId(), postedReply(CHANNEL, asked), CopyHandler.HEPHAESTUS));
        UUID request = preview.request().getId();
        personData.requestErasure(request, administrator, false, false);
        personData.run(request);

        var waiting = personData.get(request).request();
        assertThat(waiting.getState()).isEqualTo(PersonDataRequest.State.ERASING);
        assertThat(waiting.getWaitingFor()).isEqualTo(PersonDataRequest.WaitingFor.SLACK_REPLY_DELETION);
        var ask = removal(asked);
        assertThat(ask)
                .containsEntry("wanted", "GONE")
                .containsEntry("subject_account_id", null)
                .containsEntry("native_recipient", null)
                .containsEntry("wanted_revision", 1);
        assertThat(ask.get("expires_at")).isNotNull();
        replyDeletions.remove(request);
        assertThat(removal(asked))
                .containsEntry("wanted_revision", 1)
                .containsEntry("expires_at", ask.get("expires_at"));

        answerDeletes(request);
        personData.run(request);

        assertComplete(request);
        assertThat(deleted).containsExactly(postedReply(CHANNEL, asked));
        assertThat(replyRecords(request)).isZero();
        // #5979: the pass that settled the reply recorded it once, for a later recovery; the waiting pass did not. The
        // fact names the reply by digest only.
        assertThat(jdbc.queryForList(
                        "SELECT refs->>'accountId' || ' ' || (refs->'replyDigests')::text FROM privacy_journal"
                                + " WHERE kind='SLACK_REPLIES_SETTLED' AND erasure_request_id=?",
                        String.class,
                        request))
                .containsExactly(developer + " [\""
                        + PersonDataReplyDeletions.digest(workspace.getId(), postedReply(CHANNEL, asked)) + "\"]");
    }

    /**
     * #5584: the feedback and its copy passed the retention, and the reply that showed them is still in a teammate's DM.
     * Only the kept place names it, because an erasure finds the answers in the person's own DMs without a copy.
     */
    @Test
    void shouldDeleteASlackReplyWhoseFeedbackRetentionDeletedBefore() {
        long mate = teammate();
        Asked asked = deliveredTo(mate, "D0RETAINED", developer);
        retention.purgeWorkspace(workspace.getId(), Instant.now().plus(Duration.ofDays(1)));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM feedback_copy WHERE workspace_id=?", Long.class, workspace.getId()))
                .isZero();

        var preview = personData.preview(administrator, developer, List.of());
        assertThat(preview.copies())
                .containsExactly(
                        new ListedCopy(workspace.getId(), postedReply("D0RETAINED", asked), CopyHandler.HEPHAESTUS));
        UUID request = preview.request().getId();
        personData.requestErasure(request, administrator, false, false);
        finishErasure(request);

        assertComplete(request);
        assertThat(deleted).containsExactly(postedReply("D0RETAINED", asked));
    }

    /**
     * #5447 C1 rows 10 and 26: the developer's own account deletion waits while Hephaestus deletes the reply. The
     * deletion job returns normally while it waits, so the hourly sweep counts no failure.
     */
    @Test
    void shouldFinishTheAccountDeletionAfterHephaestusDeletesTheDeliveredReply() {
        Asked asked = delivered();

        assertThat(deletions.requestDeletion(developer)).isEqualTo(AccountDeletionAdmission.Finish.HEPHAESTUS);
        UUID request = accountDeletionRequest();
        personData.eraseForAccount(developer);
        assertThat(personData.get(request).request().getWaitingFor())
                .isEqualTo(PersonDataRequest.WaitingFor.SLACK_REPLY_DELETION);
        answerDeletes(request);
        personData.run(request);

        assertComplete(request);
        assertThat(deleted).containsExactly(postedReply(CHANNEL, asked));
    }

    /**
     * #5447 A14: an administrator who could not confirm that the reply is gone finishes the erasure. The journal records
     * that a copy is not confirmed gone, never that it was removed, so recovery replays what happened.
     */
    @Test
    void shouldFinishAnErasureWhoseListedReplyIsNotConfirmedGoneAndRecordItSo() {
        unconfirmed();
        UUID request = personData
                .preview(administrator, developer, List.of())
                .request()
                .getId();
        // A resolution is one of the two: a request that claims both erases nothing.
        assertThatThrownBy(() -> personData.requestErasure(request, administrator, true, true))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode().value()).isEqualTo(400));
        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.PREVIEW);

        personData.requestErasure(request, administrator, false, true);
        personData.run(request);

        assertComplete(request);
        var fact = jdbc.queryForObject(
                "SELECT refs::text FROM privacy_journal WHERE kind='PERSON_ERASED' AND entry_id=?",
                String.class,
                request);
        assertThat(fact).contains("\"externalCopiesUnconfirmed\": true").contains("\"externalCopiesRemoved\"");
        assertThat(fact).doesNotContain("\"externalCopiesRemoved\": true");
    }

    /** #5447 B2-1: the administrator chooses "removed" in the dialog; the journal records that the copies are gone. */
    @Test
    void shouldRecordTheRemovedChoiceOfTheEraseDialog() {
        unconfirmed();
        UUID request = previewId();

        erase(request, Map.of("externalCopiesRemoved", true)).expectStatus().isOk();
        personData.run(request);

        assertComplete(request);
        assertThat(erasureFacts(request))
                .singleElement()
                .satisfies(fact -> assertThat(fact)
                        .contains("\"externalCopiesRemoved\": true")
                        .doesNotContain("externalCopiesUnconfirmed"));
    }

    /**
     * #5447 B2-2: the administrator could not find a listed reply and finishes anyway. The journal records that a copy is
     * not confirmed gone, never that it was removed.
     */
    @Test
    void shouldRecordTheNotConfirmedGoneChoiceOfTheEraseDialog() {
        unconfirmed();
        UUID request = previewId();

        erase(request, Map.of("externalCopiesRemoved", false, "externalCopiesUnconfirmed", true))
                .expectStatus()
                .isOk();
        personData.run(request);

        assertComplete(request);
        assertThat(erasureFacts(request))
                .singleElement()
                .satisfies(fact -> assertThat(fact)
                        .contains("\"externalCopiesUnconfirmed\": true")
                        .contains("\"externalCopiesRemoved\": false"));
    }

    /** #5447 B2-4: a body that says both refuses before it erases anything. */
    @Test
    void shouldRefuseABodyWithBothResolutionsAndEraseNothing() {
        unconfirmed();
        UUID request = previewId();
        Account.Status before =
                accountRepository.findById(developer).orElseThrow().getStatus();

        bothResolutions(request).expectStatus().isBadRequest().expectBody(Void.class);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.PREVIEW);
        assertThat(erasureFacts(request)).isEmpty();
        assertThat(accountRepository.findById(developer).orElseThrow().getStatus())
                .isEqualTo(before);
    }

    /** #5447 B2-4: a stopped account deletion refuses both resolutions and stays stopped. */
    @Test
    void shouldRefuseBothResolutionsForAStoppedAccountDeletion() {
        unconfirmed();
        UUID request = admitAccountDeletionThatWaitsForAnAdministrator();
        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        int facts = erasureFacts(request).size();

        bothResolutions(request).expectStatus().isBadRequest().expectBody(Void.class);

        var stopped = personData.get(request).request();
        assertThat(stopped.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.getFailureCode()).isEqualTo("EXTERNAL_COPIES_REQUIRE_REMOVAL");
        assertThat(erasureFacts(request)).hasSize(facts);
    }

    /** #5447 B2-4: a running erasure refuses both resolutions instead of answering as for a repeat. */
    @Test
    void shouldRefuseBothResolutionsForARunningErasure() {
        unconfirmed();
        UUID request = previewId();
        erase(request, Map.of("externalCopiesRemoved", true)).expectStatus().isOk();
        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.ERASING);

        bothResolutions(request).expectStatus().isBadRequest().expectBody(Void.class);

        assertThat(erasureFacts(request))
                .singleElement()
                .satisfies(fact -> assertThat(fact).doesNotContain("externalCopiesUnconfirmed"));
    }

    /**
     * #5447 B2-5: the administrator resumes a stopped account deletion with "not confirmed gone". It finishes, and the
     * journal records that resolution for the request.
     */
    @Test
    void shouldResumeAStoppedAccountDeletionWhoseReplyIsNotConfirmedGone() {
        unconfirmed();
        UUID request = admitAccountDeletionThatWaitsForAnAdministrator();

        erase(request, Map.of("externalCopiesRemoved", false, "externalCopiesUnconfirmed", true))
                .expectStatus()
                .isOk();
        personData.run(request);

        assertComplete(request);
        assertThat(erasureFacts(request))
                .anySatisfy(fact -> assertThat(fact)
                        .contains("\"externalCopiesUnconfirmed\": true")
                        .contains("\"externalCopiesRemoved\": false"))
                .noneSatisfy(fact -> assertThat(fact).contains("\"externalCopiesRemoved\": true"));
    }

    /**
     * #5447 C1 rows 4 and 23: Slack no longer shows the channel to the app, so the reply is not proved gone. The erasure
     * stops and lists it, refuses a resume without a resolution, and completes after "not confirmed gone".
     */
    @Test
    void shouldStopForAReplyWhoseChannelSlackNoLongerShowsAndFinishAfterTheAdministratorResolvesIt() {
        slack.add(new SlackReplyDeletion.Outcome.NotDeletable("channel_not_found"));
        Asked asked = delivered();
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        finishErasure(request);

        var stopped = personData.get(request);
        assertThat(stopped.request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.request().getFailureCode()).isEqualTo("EXTERNAL_COPIES_REQUIRE_REMOVAL");
        assertThat(stopped.copies())
                .containsExactly(
                        new ListedCopy(workspace.getId(), postedReply(CHANNEL, asked), CopyHandler.DELETE_FAILED));
        assertThatThrownBy(() -> personData.requestErasure(request, administrator, false, false))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.FAILED);

        personData.requestErasure(request, administrator, false, true);
        personData.run(request);

        assertComplete(request);
        assertThat(erasureFacts(request))
                .anySatisfy(fact -> assertThat(fact).contains("\"externalCopiesUnconfirmed\": true"));
    }

    /** #5447 C1 row 5: a revoked token is final; Hephaestus tries once and lists the reply. */
    @Test
    void shouldListAReplyAtOnceWhenSlackRevokedTheToken() {
        slack.add(new SlackReplyDeletion.Outcome.NotDeletable("token_revoked"));
        Asked asked = delivered();
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        finishErasure(request);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(deleted).hasSize(1).containsOnly(postedReply(CHANNEL, asked));
    }

    /** #5447 C1 row 6: Silent Mode says "not now"; the delete tries again and the erasure completes. */
    @Test
    void shouldDeleteTheReplyAfterSilentModeEnds() {
        slack.add(new SlackReplyDeletion.Outcome.Transient("silent_mode_engaged", null));
        slack.add(new SlackReplyDeletion.Outcome.Deleted());
        Asked asked = delivered();
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        finishErasure(request);

        assertComplete(request);
        assertThat(deleted).hasSize(2).containsOnly(postedReply(CHANNEL, asked));
    }

    /**
     * Slack keeps answering "not now". The deletes go on until the last time of the removal, 24 hours after the erasure
     * asked for it, however many attempts that takes. Then the erasure stops and lists the reply.
     */
    @Test
    void shouldTryAReplyUntilItsLastTimeAndThenListIt() {
        int attempts = 31;
        for (int i = 0; i < attempts; i++) slack.add(new SlackReplyDeletion.Outcome.Transient("ratelimited", null));
        Asked asked = delivered();
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        personData.run(request);
        assertThat(((Timestamp) Objects.requireNonNull(removal(asked).get("expires_at"))).toInstant())
                .isCloseTo(Instant.now().plus(Duration.ofHours(24)), within(5, ChronoUnit.MINUTES));

        for (int i = 0; i < attempts; i++) {
            assertThat(openLanes(request)).hasSize(1);
            answerLane(openLanes(request).getFirst());
        }
        assertThat(openLanes(request)).hasSize(1);
        expire(asked, request);
        personData.run(request);

        var stopped = personData.get(request);
        assertThat(stopped.request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.request().getFailureCode()).isEqualTo("EXTERNAL_COPIES_REQUIRE_REMOVAL");
        assertThat(stopped.copies())
                .containsExactly(
                        new ListedCopy(workspace.getId(), postedReply(CHANNEL, asked), CopyHandler.DELETE_FAILED));
        assertThat(jdbc.queryForList(
                        "SELECT outcome FROM person_data_reply_deletion WHERE request_id=?", String.class, request))
                .containsExactly("DELETE_RETRY_EXHAUSTED");
        assertThat(deleted).hasSize(attempts).containsOnly(postedReply(CHANNEL, asked));
    }

    /**
     * #5447 C1 row 12: the administrator resolved the copy that the preview listed for them. That resolution does not
     * cover the reply whose delete later fails: the erasure stops again for it.
     */
    @Test
    void shouldStopAgainForAFailedDeleteThatTheAdmissionResolutionDidNotCover() {
        slack.add(new SlackReplyDeletion.Outcome.NotDeletable("token_revoked"));
        unconfirmed();
        Asked posted = delivered();
        UUID request = previewId();
        personData.requestErasure(request, administrator, true, false);
        finishErasure(request);

        var stopped = personData.get(request);
        assertThat(stopped.request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.copies())
                .filteredOn(copy -> copy.handler() == CopyHandler.DELETE_FAILED)
                .extracting(ListedCopy::locator)
                .containsExactly(postedReply(CHANNEL, posted));
        personData.requestErasure(request, administrator, false, true);
        personData.run(request);

        assertComplete(request);
    }

    /**
     * #5447 with #5258: Resume finds a reply that the frozen selection lacks. Hephaestus deletes it, so Resume asks the
     * administrator for nothing, and the erasure deletes both replies. The admission refuses every later write, so the
     * test takes the reply out of the frozen selections instead.
     */
    @Test
    void shouldDeleteAReplyThatResumeFindsWithoutAskingTheAdministrator() {
        Asked first = delivered();
        Asked later = delivered();
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        dropFromSelection(request, "feedback_copy", "id", copyOf(later));
        dropFromSelection(request, SlackReplyDeletion.STORE, "locator", postedReply(CHANNEL, later));
        // The location of the person's own answer names the reply too.
        dropFromSelection(request, "feedback_copy_location", "locator", postedReply(CHANNEL, later));
        jdbc.update(
                "UPDATE person_data_request SET state='FAILED',failure_code='SELECTION_INCOMPLETE' WHERE id=?",
                request);
        assertThat(personData.get(request).copies())
                .containsExactly(
                        new ListedCopy(workspace.getId(), postedReply(CHANNEL, first), CopyHandler.HEPHAESTUS));

        personData.requestErasure(request, administrator, false, false);

        assertThat(personData.get(request).copies())
                .containsExactlyInAnyOrder(
                        new ListedCopy(workspace.getId(), postedReply(CHANNEL, first), CopyHandler.HEPHAESTUS),
                        new ListedCopy(workspace.getId(), postedReply(CHANNEL, later), CopyHandler.HEPHAESTUS));
        finishErasure(request);

        assertComplete(request);
        assertThat(deleted).containsExactlyInAnyOrder(postedReply(CHANNEL, first), postedReply(CHANNEL, later));
    }

    /** Takes the rows whose {@code column} is {@code value} out of the request's frozen selection of {@code store}. */
    private void dropFromSelection(UUID request, String store, String column, String value) {
        String rows = "{" + store + ",rows}";
        jdbc.update("""
                UPDATE person_data_request SET selections_json = jsonb_set(selections_json::jsonb, ?::text[],
                    (SELECT coalesce(jsonb_agg(row_key), '[]'::jsonb)
                       FROM jsonb_array_elements(selections_json::jsonb #> ?::text[]) row_key
                      WHERE row_key #>> ?::text[] <> ?))::text
                WHERE id = ?
                """, rows, rows, "{columns," + column + "}", value, request);
    }

    /** #5447 C1 row 25: a waiting request rests until its next check while its delete may still run. */
    @Test
    void shouldRestAWaitingRequestWhileItsDeleteMayStillRun() {
        // Slack keeps saying "not now", so the delete stays live whenever the outbox runs it.
        slack.add(new SlackReplyDeletion.Outcome.Transient("silent_mode_engaged", null));
        delivered();
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        personData.run(request);

        personData.run(request);

        var resting = personData.get(request).request();
        assertThat(resting.getState()).isEqualTo(PersonDataRequest.State.ERASING);
        assertThat(resting.getNextCheckAt()).isAfter(resting.getWaitingSince());
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM person_data_request WHERE id=? AND (next_check_at IS NULL"
                                + " OR next_check_at<=clock_timestamp())",
                        Long.class,
                        request))
                .isZero();

        assertThat(replyDeletions.stillDeleting(request)).isTrue();
        assertThat(jdbc.update(
                        "UPDATE person_data_reply_deletion SET locator=split_part(locator,'?',1) WHERE request_id=?",
                        request))
                .isOne();
        assertThat(replyDeletions.stillDeleting(request)).isFalse();
    }

    /**
     * #5447 C1 row 11: a self-deletion with a copy that only the administrator can resolve stops at admission, as on
     * main. The page lists that copy for the administrator and the reply as one that Hephaestus deletes.
     */
    @Test
    void shouldStopASelfDeletionForAnotherCopyAndListTheReplyAsHephaestuss() {
        unconfirmed();
        Asked posted = delivered();

        UUID request = admitAccountDeletionThatWaitsForAnAdministrator();

        var stopped = personData.get(request);
        assertThat(stopped.request().getFailureCode()).isEqualTo("EXTERNAL_COPIES_REQUIRE_REMOVAL");
        assertThat(stopped.copies())
                .extracting(ListedCopy::handler)
                .containsOnly(CopyHandler.ADMINISTRATOR, CopyHandler.HEPHAESTUS);
        assertThat(stopped.copies())
                .filteredOn(copy -> copy.handler() == CopyHandler.HEPHAESTUS)
                .extracting(ListedCopy::locator)
                .containsExactly(postedReply(CHANNEL, posted));
    }

    /**
     * #5447 C1 rows 14 and 20, as #5979 narrows them: a recovery run never waits, because no outbox runs during it. A
     * replayed fact that the original timeline passed the reply gate settles a reply that no delete settled in the
     * restored database, also for a request that waited (R2). The same holds when a replayed disconnect left the reply
     * no way to Slack (R9): the gate reads only the replayed facts.
     */
    @Test
    void shouldFinishARecoveryRunWhoseReplyTheOriginalTimelineSettled() {
        Asked asked = delivered();
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        personData.run(request);
        assertThat(personData.get(request).request().getWaitingFor()).isNotNull();

        personData.runRecovery(
                request,
                new PersonDataReplyDeletions.Evidence(
                        true, Set.of(PersonDataReplyDeletions.digest(workspace.getId(), postedReply(CHANNEL, asked)))));

        assertComplete(request);
    }

    /**
     * #5979: a settled fact names a reply by the digest of its workspace and locator. The same locator in another
     * workspace is another reply, so a fact that names it settles nothing here, and the request waits.
     */
    @Test
    void shouldNotSettleAReplyWithTheDigestOfTheSameLocatorInAnotherWorkspace() {
        Asked asked = delivered();
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        personData.run(request);

        personData.runRecovery(
                request,
                new PersonDataReplyDeletions.Evidence(
                        true,
                        Set.of(PersonDataReplyDeletions.digest(workspace.getId() + 1, postedReply(CHANNEL, asked)))));

        var stopped = personData.get(request).request();
        assertThat(stopped.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.getFailureCode()).isEqualTo("EXTERNAL_COPIES_REQUIRE_REMOVAL");
        assertThat(resolvedReplies(request)).containsExactly(Map.entry(postedReply(CHANNEL, asked), false));
    }

    /**
     * #5979 R3 and R10: a replayed resolution alone, often the admission's, does not settle a reply that no delete
     * settled. Recovery stops the request for an administrator. The restored removal ran out meanwhile, which does not
     * answer the Resume: the pass after it asks again with a new last time. Resume needs no confirmation for a reply
     * that Hephaestus deletes; the delete then runs, and the erasure completes.
     */
    @Test
    void shouldStopARecoveryRunForAReplyThatNoDeleteSettledAndDeleteItAfterResume() {
        Asked asked = delivered();
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        personData.run(request);
        expire(asked, request);

        personData.runRecovery(request, new PersonDataReplyDeletions.Evidence(true, Set.of()));

        var stopped = personData.get(request);
        assertThat(stopped.request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.request().getFailureCode()).isEqualTo("EXTERNAL_COPIES_REQUIRE_REMOVAL");
        assertThat(stopped.copies())
                .containsExactly(
                        new ListedCopy(workspace.getId(), postedReply(CHANNEL, asked), CopyHandler.HEPHAESTUS));
        assertThat(jdbc.queryForList(
                        "SELECT outcome, resolved_at FROM person_data_reply_deletion WHERE request_id=?", request))
                .singleElement()
                .satisfies(reply ->
                        assertThat(reply).containsEntry("outcome", null).containsEntry("resolved_at", null));

        personData.requestErasure(request, administrator, false, false);
        finishErasure(request);

        assertComplete(request);
        assertThat(deleted).containsExactly(postedReply(CHANNEL, asked));
    }

    /** #5447 C1 row 14 and #5979 R4: with no evidence, a recovery run stops for the frozen reply and enqueues nothing. */
    @Test
    void shouldStopARecoveryRunWhoseFrozenReplyHasNoResolution() {
        Asked asked = delivered();
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);

        personData.runRecovery(request, new PersonDataReplyDeletions.Evidence(false, Set.of()));

        var stopped = personData.get(request).request();
        assertThat(stopped.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.getFailureCode()).isEqualTo("EXTERNAL_COPIES_REQUIRE_REMOVAL");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_action WHERE idempotency_key=?", Long.class, postKey(asked)))
                .isZero();
    }

    /**
     * #5979 R5, R6 and R8: the restored database shows one delete that failed and one reply with no outcome. A replayed
     * resolution covers the failed one, because only a Resume after the recovery point can have recorded it. It does not
     * cover the other, so the request stops either way, and without a resolution both stay unresolved.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldResolveOnlyTheFailedDeleteWithAReplayedResolution(boolean resolution) {
        slack.add(new SlackReplyDeletion.Outcome.NotDeletable("token_revoked"));
        Asked failed = delivered();
        Asked pending = delivered();
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        personData.run(request);
        answerLane(postKey(failed));
        replyDeletions.remove(request);

        personData.runRecovery(request, new PersonDataReplyDeletions.Evidence(resolution, Set.of()));

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(resolvedReplies(request))
                .containsEntry(postedReply(CHANNEL, failed), resolution)
                .containsEntry(postedReply(CHANNEL, pending), false);
    }

    /** #5979 R7: a reply that the restored database shows as deleted needs no evidence; the recovery run completes. */
    @Test
    void shouldFinishARecoveryRunWhoseReplyTheRestoredDatabaseShowsDeleted() {
        delivered();
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        personData.run(request);
        answerDeletes(request);
        replyDeletions.remove(request);

        personData.runRecovery(request, new PersonDataReplyDeletions.Evidence(false, Set.of()));

        assertComplete(request);
    }

    /** Whether each of the request's replies is resolved, by locator. */
    private Map<String, Boolean> resolvedReplies(UUID request) {
        Map<String, Boolean> resolved = new HashMap<>();
        jdbc.query(
                "SELECT locator, resolved_at IS NOT NULL FROM person_data_reply_deletion WHERE request_id=?",
                rs -> {
                    resolved.put(rs.getString(1), rs.getBoolean(2));
                },
                request);
        return resolved;
    }

    /** The action of a reply, which holds its post or its removal. */
    private Map<String, @Nullable Object> removal(Asked asked) {
        return jdbc.queryForMap(
                "SELECT state,wanted,wanted_revision,subject_account_id,native_recipient,expires_at,"
                        + "payload->>'erased' AS erased FROM agent_action WHERE idempotency_key=?",
                postKey(asked));
    }

    /**
     * #5447 C1 row 29, within one request: each reply's delete has a lane of its own. A reply that keeps answering "not
     * now" holds back no other reply, so every reply's 24 h cap runs at once and the wait stays within it.
     */
    @Test
    void shouldNotHoldOneReplysDeleteBehindAnotherThatWaits() {
        long mate = teammate();
        delivered();
        deliveredTo(mate, "D0SECOND", developer);
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        personData.run(request);
        var lanes = openLanes(request);
        assertThat(lanes).hasSize(2);

        slack.add(new SlackReplyDeletion.Outcome.Transient("silent_mode_engaged", null));
        answerLane(lanes.get(0));
        answerLane(lanes.get(1));

        assertThat(openLanes(request)).containsExactly(lanes.get(0));
        replyDeletions.remove(request);
        assertThat(jdbc.queryForList(
                        "SELECT outcome FROM person_data_reply_deletion WHERE request_id=?", String.class, request))
                .containsExactlyInAnyOrder(null, "DELETED");
    }

    /** #5447 C1 row 16: two replies, one delete each; the erasure waits until Slack answered both. */
    @Test
    void shouldWaitForEveryReplyThatItDeletes() {
        long mate = teammate();
        Asked own = delivered();
        Asked other = deliveredTo(mate, "D0TEAMMATE", developer);
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        personData.run(request);

        answerOnce(request);
        personData.run(request);
        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.ERASING);

        answerDeletes(request);
        personData.run(request);
        assertComplete(request);
        assertThat(deleted).containsExactlyInAnyOrder(postedReply(CHANNEL, own), postedReply("D0TEAMMATE", other));
    }

    /**
     * #5447 C1 row 21: a retention deletes the feedback, and with it the copy that named the reply, while the delete
     * waits. The erasure still lists the reply from its frozen record when the delete fails.
     */
    @Test
    void shouldListAFrozenReplyWhoseCopyWasDeletedDuringTheWait() {
        slack.add(new SlackReplyDeletion.Outcome.NotDeletable("token_revoked"));
        Asked asked = delivered();
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        personData.run(request);
        jdbc.update(
                "DELETE FROM feedback WHERE workspace_id=? AND id IN (SELECT feedback_id FROM feedback_copy"
                        + " WHERE chat_locator=?)",
                workspace.getId(),
                postedReply(CHANNEL, asked));

        answerDeletes(request);
        personData.run(request);

        var stopped = personData.get(request);
        assertThat(stopped.request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.copies())
                .containsExactly(
                        new ListedCopy(workspace.getId(), postedReply(CHANNEL, asked), CopyHandler.DELETE_FAILED));
    }

    /**
     * #5447 C1 row 29: each erasure has its own lane. A delete that keeps saying "not now" holds back no other
     * request's delete in the same workspace.
     */
    @Test
    void shouldNotHoldAnotherRequestsDeleteBehindOneThatWaits() {
        long mate = teammate();
        delivered();
        deliveredTo(mate, "D0WAITING", mate);
        UUID first = previewId();
        UUID second =
                personData.preview(administrator, mate, List.of()).request().getId();
        personData.requestErasure(first, administrator, false, false);
        personData.requestErasure(second, administrator, false, false);
        personData.run(first);
        personData.run(second);

        slack.add(new SlackReplyDeletion.Outcome.Transient("silent_mode_engaged", null));
        answerOnce(first);
        answerDeletes(second);
        personData.run(second);

        assertComplete(second);
        assertThat(personData.get(first).request().getState()).isEqualTo(PersonDataRequest.State.ERASING);
    }

    /**
     * #5447 C1 row 33: one reply showed feedback about two people. The first erasure deletes it, the second one finds
     * that on the action of the reply, and both complete.
     */
    @Test
    void shouldCompleteTwoErasuresThatListTheSameReply() {
        long mate = teammate();
        Asked shared = deliveredTo(developer, CHANNEL, developer, mate);
        UUID first = previewId();
        UUID second =
                personData.preview(administrator, mate, List.of()).request().getId();
        personData.requestErasure(first, administrator, false, false);
        personData.requestErasure(second, administrator, false, false);

        finishErasure(first);
        finishErasure(second);

        assertComplete(first);
        assertComplete(second);
        assertThat(deleted).containsExactly(postedReply(CHANNEL, shared));
    }

    /** Slack refused the delete for the first erasure. That answers the first one, and the second one asks again. */
    @Test
    void shouldAskAgainForASecondErasureWhenTheFirstDeleteFailed() {
        long mate = teammate();
        Asked shared = deliveredTo(developer, CHANNEL, developer, mate);
        slack.add(new SlackReplyDeletion.Outcome.NotDeletable("cant_delete_message"));
        UUID first = previewId();
        UUID second =
                personData.preview(administrator, mate, List.of()).request().getId();
        personData.requestErasure(first, administrator, false, false);
        personData.requestErasure(second, administrator, false, false);

        finishErasure(first);
        assertThat(personData.get(first).request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        finishErasure(second);

        assertComplete(second);
        assertThat(deleted).containsExactly(postedReply(CHANNEL, shared), postedReply(CHANNEL, shared));
    }

    /** #6793: such a copy does not stop an admission either, because no Resume could end that stop. */
    @Test
    void shouldAdmitAnErasureAfterAnotherErasureDeletedASettledAnswer() {
        long mate = teammate();
        deliveredTo(developer, CHANNEL, developer, mate);
        UUID first = previewId();
        personData.requestErasure(first, administrator, false, false);
        finishErasure(first);
        assertComplete(first);

        UUID second =
                personData.preview(administrator, mate, List.of()).request().getId();
        personData.requestErasure(second, administrator, false, false);
        finishErasure(second);

        assertComplete(second);
    }

    /**
     * #5842: the erasure deletes each answer to the person that Slack confirmed. An answer to a teammate that showed
     * nothing about the person stays.
     */
    @Test
    void shouldDeleteEveryConfirmedAnswerInThePersonsOwnDm() {
        Asked first = answered(developer, CHANNEL);
        Asked second = answered(developer, CHANNEL);
        answered(teammate(), "D0UNRELATED");

        var preview = personData.preview(administrator, developer, List.of());
        assertThat(preview.externalDeliveries()).isEmpty();
        assertThat(preview.copies())
                .containsExactlyInAnyOrder(
                        new ListedCopy(workspace.getId(), postedReply(CHANNEL, first), CopyHandler.HEPHAESTUS),
                        new ListedCopy(workspace.getId(), postedReply(CHANNEL, second), CopyHandler.HEPHAESTUS));
        UUID request = preview.request().getId();
        personData.requestErasure(request, administrator, false, false);
        finishErasure(request);

        assertComplete(request);
        assertThat(deleted).containsExactlyInAnyOrder(postedReply(CHANNEL, first), postedReply(CHANNEL, second));
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList(
                                "SELECT locator FROM feedback_copy_location WHERE workspace_id=?",
                                String.class,
                                workspace.getId()))
                .hasSize(1)
                .allMatch(locator -> locator.startsWith("slack:" + TEAM + "/D0UNRELATED/"));
    }

    @Test
    void shouldListTheDmOfASelectedFeedbackCopyAlongsideItsReceipt() {
        long mate = teammate();
        Asked asked = deliveredTo(mate, "D0OTHER", developer);
        jdbc.update(
                "UPDATE feedback_copy SET chat_earlier=? WHERE chat_locator=?",
                unconfirmedAnswers("D0OTHER", asked, 1),
                postedReply("D0OTHER", asked));

        assertThat(personData.preview(administrator, developer, List.of()).copies())
                .containsExactlyInAnyOrder(
                        new ListedCopy(workspace.getId(), postedReply("D0OTHER", asked), CopyHandler.HEPHAESTUS),
                        new ListedCopy(
                                workspace.getId(),
                                "slack:" + TEAM + "/D0OTHER?after=" + asked.slackTs() + "&answers=1",
                                CopyHandler.ADMINISTRATOR));
    }

    /** #5842: Slack refuses to delete an answer, so the erasure lists it until the administrator resolves it. */
    @Test
    void shouldListAnOwnAnswerThatSlackDoesNotDelete() {
        slack.add(new SlackReplyDeletion.Outcome.NotDeletable("token_revoked"));
        Asked plain = answered(developer, CHANNEL);
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        finishErasure(request);

        var stopped = personData.get(request);
        assertThat(stopped.request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.copies())
                .containsExactly(
                        new ListedCopy(workspace.getId(), postedReply(CHANNEL, plain), CopyHandler.DELETE_FAILED));

        personData.requestErasure(request, administrator, false, true);
        personData.run(request);
        assertComplete(request);
    }

    /** #5842: Slack confirms an answer after the preview froze the replies, before or after the admission. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldDeleteAnOwnAnswerThatSlackConfirmsAfterThePreview(boolean beforeTheAdmission) {
        Asked underWay = sending(CHANNEL, Duration.ZERO);
        UUID request = previewId();
        Asked plain;
        if (beforeTheAdmission) {
            plain = confirmed(underWay);
            personData.requestErasure(request, administrator, false, false);
        } else {
            personData.requestErasure(request, administrator, false, false);
            plain = confirmed(underWay);
        }
        finishErasure(request);

        assertComplete(request);
        assertThat(deleted).containsExactly(postedReply(CHANNEL, plain));
    }

    /** #5842: the erasure waits while an answer is on its way, and deletes it once Slack confirms it. */
    @Test
    void shouldWaitForAnAnswerOnItsWayAndDeleteItWhenSlackConfirmsIt() {
        Asked onItsWay = sending(CHANNEL, Duration.ZERO);
        UUID request = previewId();
        assertThat(personData.get(request).copies()).isEmpty();
        personData.requestErasure(request, administrator, false, false);

        personData.run(request);

        var waiting = personData.get(request).request();
        assertThat(waiting.getState()).isEqualTo(PersonDataRequest.State.ERASING);
        assertThat(waiting.getWaitingFor()).isEqualTo(PersonDataRequest.WaitingFor.SLACK_REPLY_DELETION);

        Asked sent = confirmed(onItsWay);
        finishErasure(request);

        assertComplete(request);
        assertThat(deleted).containsExactly(postedReply(CHANNEL, sent));
    }

    /** #5842: Slack never confirmed an answer that was on its way at the admission, so the administrator gets it. */
    @Test
    void shouldStopForAnAnswerOnItsWayThatSlackNeverConfirms() {
        Asked onItsWay = sending(CHANNEL, Duration.ZERO);
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        personData.run(request);

        unanswered(onItsWay);
        personData.run(request);

        var stopped = personData.get(request);
        assertThat(stopped.request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.request().getFailureCode()).isEqualTo("EXTERNAL_COPIES_REQUIRE_REMOVAL");
        assertThat(stopped.copies())
                .containsExactly(
                        new ListedCopy(workspace.getId(), unconfirmedAnswers(onItsWay, 1), CopyHandler.ADMINISTRATOR));
        assertThatThrownBy(() -> personData.requestErasure(request, administrator, false, false))
                .isInstanceOf(ResponseStatusException.class);

        personData.requestErasure(request, administrator, false, true);
        personData.run(request);

        assertComplete(request);
        assertThat(deleted).isEmpty();
    }

    /**
     * #5842: the administrator resolved an earlier unconfirmed answer of the DM at the admission. The one on its way
     * then ends unconfirmed too, so the DM's one line counts both, and the administrator is asked again.
     */
    @Test
    void shouldCountBothAnswersInOneLineWhenASecondOneEndsUnconfirmedInTheSameDm() {
        Asked earlier = sending(CHANNEL, Duration.ofHours(2));
        unanswered(earlier);
        Asked onItsWay = sending(CHANNEL, Duration.ZERO);
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, true);

        personData.run(request);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.ERASING);
        assertThat(personData.get(request).copies())
                .containsExactly(
                        new ListedCopy(workspace.getId(), unconfirmedAnswers(earlier, 1), CopyHandler.ADMINISTRATOR));

        unanswered(onItsWay);
        personData.run(request);

        var stopped = personData.get(request);
        assertThat(stopped.request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.request().getFailureCode()).isEqualTo("EXTERNAL_COPIES_REQUIRE_REMOVAL");
        assertThat(stopped.copies())
                .containsExactly(
                        new ListedCopy(workspace.getId(), unconfirmedAnswers(earlier, 2), CopyHandler.ADMINISTRATOR));

        personData.requestErasure(request, administrator, false, true);
        personData.run(request);

        assertComplete(request);
        assertThat(deleted).isEmpty();
    }

    /**
     * #6793: the send ends without Slack's confirmation between the administrator's confirmation and the first pass. The
     * second selection then freezes the line, so the reply step would not find it new. It stops the request before any
     * store, for a DM without a line and for one whose confirmed line now counts another answer.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldStopBeforeTheFirstStepWhenASendEndsUnconfirmedAfterTheAdmission(boolean confirmedLine) {
        @Nullable Asked earlier = null;
        if (confirmedLine) {
            earlier = sending(CHANNEL, Duration.ofHours(2));
            unanswered(earlier);
        }
        Asked onItsWay = sending(CHANNEL, Duration.ZERO);
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, confirmedLine);
        unanswered(onItsWay);

        personData.run(request);

        var stopped = personData.get(request);
        assertThat(stopped.request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.request().getFailureCode()).isEqualTo("EXTERNAL_COPIES_REQUIRE_REMOVAL");
        assertThat(stopped.request().getCompletedJson())
                .as("no store has a receipt")
                .isEqualTo("{}");
        assertThat(stopped.copies())
                .containsExactly(new ListedCopy(
                        workspace.getId(),
                        earlier == null ? unconfirmedAnswers(onItsWay, 1) : unconfirmedAnswers(earlier, 2),
                        CopyHandler.ADMINISTRATOR));
        assertThatThrownBy(() -> personData.requestErasure(request, administrator, false, false))
                .isInstanceOf(ResponseStatusException.class);

        personData.requestErasure(request, administrator, false, true);
        personData.run(request);

        assertComplete(request);
        assertThat(deleted).isEmpty();
    }

    /**
     * The request selected again, and waits for a send. Then an upgrade registers a store, and the send ends without
     * Slack's confirmation. The selection for the new store also freezes the line, and must stop for it: the reply step
     * would not find it new.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldStopForASendThatEndsUnconfirmedBeforeAPassSelectsANewStore(boolean confirmedLine) {
        @Nullable Asked earlier = null;
        if (confirmedLine) {
            earlier = sending(CHANNEL, Duration.ofHours(2));
            unanswered(earlier);
        }
        Asked onItsWay = sending(CHANNEL, Duration.ZERO);
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, confirmedLine);
        personData.run(request);
        assertThat(personData.get(request).request().getWaitingFor())
                .isEqualTo(PersonDataRequest.WaitingFor.SLACK_REPLY_DELETION);
        jdbc.update(
                "UPDATE person_data_request SET selections_json=(selections_json::jsonb - 'agent_run')::text WHERE id=?",
                request);
        unanswered(onItsWay);

        personData.run(request);

        var stopped = personData.get(request);
        assertThat(stopped.request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.request().getFailureCode()).isEqualTo("EXTERNAL_COPIES_REQUIRE_REMOVAL");
        assertThat(stopped.copies())
                .containsExactly(new ListedCopy(
                        workspace.getId(),
                        earlier == null ? unconfirmedAnswers(onItsWay, 1) : unconfirmedAnswers(earlier, 2),
                        CopyHandler.ADMINISTRATOR));

        personData.requestErasure(request, administrator, false, true);
        personData.run(request);

        assertComplete(request);
        assertThat(deleted).isEmpty();
    }

    /**
     * The request selected again, waited for a send and stopped at a store. The send ends without Slack's confirmation.
     * A Resume refuses once and lists the line, also when it carries a resolution. Only the administrator's next Resume
     * goes on: a recovery in between leaves the request stopped.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldListTheLineOfASendThatEndedSinceBeforeAResumeConfirmsIt(boolean confirmedLine) {
        var stopped = stoppedAfterItSelectedAgain(confirmedLine);
        UUID request = stopped.request();

        assertThatThrownBy(() -> personData.requestErasure(request, administrator, false, true))
                .isInstanceOf(ExternalCopiesFoundOnResume.class);

        assertListsOnly(stopped);
        recovery().resume(request);
        assertListsOnly(stopped);
        assertThatThrownBy(() -> personData.requestErasure(request, administrator, false, false))
                .as("the line needs a resolution")
                .isInstanceOf(ResponseStatusException.class);

        personData.requestErasure(request, administrator, false, true);
        personData.run(request);

        assertComplete(request);
        assertThat(deleted).isEmpty();
    }

    /** The same request in a restored database: recovery leaves the line to the administrator, whose Resume confirms it. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldLeaveTheLineOfASendThatEndedSinceToTheAdministratorInARecovery(boolean confirmedLine) {
        var stopped = stoppedAfterItSelectedAgain(confirmedLine);
        UUID request = stopped.request();

        recovery().resume(request);

        assertListsOnly(stopped);

        personData.requestErasure(request, administrator, false, true);
        personData.run(request);

        assertComplete(request);
        assertThat(deleted).isEmpty();
    }

    /** With no send since, the line that the administrator confirmed does not stop a recovery again. */
    @Test
    void shouldGoOnInARecoveryWithTheLineThatTheAdministratorConfirmed() {
        Asked earlier = sending(CHANNEL, Duration.ofHours(2));
        unanswered(earlier);
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, true);
        jdbc.update(
                "UPDATE person_data_request SET state='FAILED',failure_code='STORE_ERASURE_FAILED',"
                        + "selected_again_at=now(),listed_copies_json=NULL WHERE id=?",
                request);

        recovery().resume(request);
        personData.run(request);

        assertComplete(request);
    }

    /** No page has shown the place of an answer that ended since, so a Resume stops once for it, whichever step passed. */
    @Test
    void shouldStopAResumeOnceForALineAfterTheReplyStepPassed() {
        var stopped = stoppedAfterItSelectedAgain(false);
        settledReplies(stopped.request());

        assertThatThrownBy(() -> personData.requestErasure(stopped.request(), administrator, false, true))
                .isInstanceOf(ExternalCopiesFoundOnResume.class);
        assertListsOnly(stopped);

        personData.requestErasure(stopped.request(), administrator, false, true);
        personData.run(stopped.request());

        assertComplete(stopped.request());
    }

    /**
     * On a server with Slack off, the reply store selects no line. A Resume then refuses once for the line of an answer
     * that only the rebuild finds, also when it carries a resolution.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldListTheLineOfAnAnswerThatAResumeFindsWithSlackOff(boolean confirmedLine) {
        @Nullable Asked earlier = null;
        if (confirmedLine) {
            earlier = sending(CHANNEL, Duration.ofHours(2));
            unanswered(earlier);
        }
        Asked later = sending(CHANNEL, Duration.ofHours(1));
        unanswered(later);
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, true);
        var stopped =
                new Stopped(request, earlier == null ? unconfirmedAnswers(later, 1) : unconfirmedAnswers(earlier, 2));
        dropFromSelection(request, SlackReplyDeletion.STORE, "locator", stopped.line());
        dropFromSelection(request, "feedback_copy_location", "locator", unconfirmedAnswers(later, 1));
        jdbc.update(
                "UPDATE person_data_request SET state='FAILED',failure_code='STORE_ERASURE_FAILED',"
                        + "selected_again_at=now(),listed_copies_json=NULL WHERE id=?",
                request);
        var withoutSlack = withoutSlack();

        assertThatThrownBy(() -> withoutSlack.requestErasure(request, administrator, false, true))
                .isInstanceOf(ExternalCopiesFoundOnResume.class);

        assertListsOnly(stopped);

        withoutSlack.requestErasure(request, administrator, false, true);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.ERASING);
    }

    /** The service of a server with Slack off, where the reply store selects nothing. */
    private PersonDataService withoutSlack() {
        var registry = new PersonDataRegistry(
                List.copyOf(context.getBeansOfType(DataOwner.class).values())) {
            @Override
            public Map<String, PersonDataSelection> select(PersonScope scope) {
                var selected = new HashMap<>(super.select(scope));
                selected.put(SlackReplyDeletion.STORE, new PersonDataSelection(List.of()));
                return selected;
            }
        };
        var service = new PersonDataService(
                context.getBean(PersonDataScopeResolver.class),
                registry,
                context.getBean(PersonDataRequestRepository.class),
                context.getBean(PersonDataErasureHold.class),
                context.getBean(AccountDeletion.class),
                context.getBean(PlatformTransactionManager.class),
                mapper,
                jdbc,
                context.getBean(MeterRegistry.class),
                context.getBean(PrivacyJournal.class),
                context.getBean(PrivacyJournalShipping.class),
                replyDeletions);
        return PersonDataService.class.cast(
                context.getAutowireCapableBeanFactory().initializeBean(service, "personDataWithoutSlack"));
    }

    /** @param line the DM's line of unconfirmed answers that the stopped request must list */
    private record Stopped(UUID request, String line) {}

    /** The request selected again, waited for a send and stopped at a store. Then the send ends unconfirmed. */
    private Stopped stoppedAfterItSelectedAgain(boolean confirmedLine) {
        @Nullable Asked earlier = null;
        if (confirmedLine) {
            earlier = sending(CHANNEL, Duration.ofHours(2));
            unanswered(earlier);
        }
        Asked onItsWay = sending(CHANNEL, Duration.ZERO);
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, confirmedLine);
        personData.run(request);
        assertThat(personData.get(request).request().getSelectedAgainAt()).isNotNull();
        jdbc.update(
                "UPDATE person_data_request SET state='FAILED',failure_code='STORE_ERASURE_FAILED',waiting_for=NULL,"
                        + "waiting_since=NULL,next_check_at=NULL WHERE id=?",
                request);
        unanswered(onItsWay);
        return new Stopped(request, earlier == null ? unconfirmedAnswers(onItsWay, 1) : unconfirmedAnswers(earlier, 2));
    }

    /** Erasure recovery's part that resumes a stopped request. Its profile is off in this context. */
    private RestoredPersonErasures recovery() {
        return new RestoredPersonErasures(
                personData,
                context.getBean(PersonDataRequestRepository.class),
                jdbc,
                context.getBean(AccountDeletion.class),
                transactions,
                context.getBean(PersonDataScopeResolver.class),
                context.getBean(PersonDataRegistry.class),
                context.getBean(RestoredPeople.class));
    }

    private void assertListsOnly(Stopped erasure) {
        var stopped = personData.get(erasure.request());
        assertThat(stopped.request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.copies())
                .containsExactly(new ListedCopy(workspace.getId(), erasure.line(), CopyHandler.ADMINISTRATOR));
    }

    /** #5842: a send that ended badly before the admission, found between the preview and it, needs a new preview. */
    @Test
    void shouldAskForANewPreviewWhenAnAnswerEndsUnconfirmedAfterIt() {
        Asked onItsWay = sending(CHANNEL, Duration.ZERO);
        UUID request = previewId();
        unanswered(onItsWay);

        assertThatThrownBy(() -> personData.requestErasure(request, administrator, false, false))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode().value()).isEqualTo(409));

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.PREVIEW);
        assertThat(personData.preview(administrator, developer, List.of()).copies())
                .extracting(ListedCopy::locator)
                .containsExactly(unconfirmedAnswers(onItsWay, 1));
    }

    /** Slack refused an answer: it is not in Slack, so no line counts it. */
    @Test
    void shouldListTheUnconfirmedAnswersOfEachDmInOneLine() {
        Asked first = sending(CHANNEL, Duration.ZERO);
        Asked second = sending(CHANNEL, Duration.ZERO);
        Asked elsewhere = sending("D0EARLIER", Duration.ZERO);
        for (Asked lost : List.of(first, second, elsewhere)) {
            unanswered(lost);
        }
        Asked refused = sending(CHANNEL, Duration.ZERO);
        refused(refused);

        var preview = personData.preview(administrator, developer, List.of());

        assertThat(preview.copies())
                .containsExactlyInAnyOrder(
                        new ListedCopy(workspace.getId(), unconfirmedAnswers(first, 2), CopyHandler.ADMINISTRATOR),
                        new ListedCopy(
                                workspace.getId(),
                                "slack:" + TEAM + "/D0EARLIER?after=" + elsewhere.slackTs() + "&answers=1",
                                CopyHandler.ADMINISTRATOR));
        UUID request = preview.request().getId();
        assertThatThrownBy(() -> personData.requestErasure(request, administrator, false, false))
                .isInstanceOf(ResponseStatusException.class);
        personData.requestErasure(request, administrator, true, false);
        personData.run(request);
        assertComplete(request);
        assertThat(deleted).isEmpty();
    }

    /** #5842: the wait for a send has an end. A day after it was enqueued, the answer is listed as unconfirmed. */
    @Test
    void shouldListAnAnswerThatHasBeenOnItsWayForADayInsteadOfWaiting() {
        Asked onItsWay = sending(CHANNEL, RunningActions.SLACK_SEND_LIMIT.plusMinutes(1));
        UUID request = previewId();
        assertThat(personData.get(request).copies())
                .containsExactly(
                        new ListedCopy(workspace.getId(), unconfirmedAnswers(onItsWay, 1), CopyHandler.ADMINISTRATOR));

        personData.requestErasure(request, administrator, false, true);
        personData.run(request);

        assertComplete(request);
    }

    /**
     * #5842: nothing recorded the DM of the reply. Slack does not find the message in the DM that the upgrade named,
     * which does not prove it gone.
     */
    @Test
    void shouldListAReplyWithoutARecordedDmThatSlackDoesNotFind() {
        slack.add(new SlackReplyDeletion.Outcome.NotDeletable("message_not_found"));
        Asked plain = upgradedWithoutADm();
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        finishErasure(request);

        var stopped = personData.get(request);
        assertThat(stopped.request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.copies())
                .containsExactly(new ListedCopy(
                        workspace.getId(),
                        postedReply(CHANNEL, plain) + SlackReplyDeletion.DM_UNRECORDED,
                        CopyHandler.DELETE_FAILED));
    }

    /** #5842: a later step failed after the replies were settled. The next pass still finds a reply confirmed since. */
    @Test
    void shouldDeleteAnAnswerThatSlackConfirmsBetweenTwoPasses() {
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        settledReplies(request);
        Asked sent = answered(developer, CHANNEL);

        finishErasure(request);

        assertComplete(request);
        assertThat(deleted).containsExactly(postedReply(CHANNEL, sent));
    }

    /**
     * #5449: Slack did not confirm the post. The person erasure lists the reply, and a workspace purge no longer waits for
     * the receipt that already settled the copy.
     */
    @Test
    void shouldPurgeTheWorkspaceOfAnUnconfirmedSlackReplyThatTheErasureLists() {
        Asked asked = unconfirmed();

        assertThat(personData.preview(administrator, developer, List.of()).externalDeliveries())
                .extracting(ExternalDelivery::locator)
                .containsExactly("slack:" + TEAM + "/" + CHANNEL + "?after=" + asked.slackTs() + "&question="
                        + asked.question());
        transactions.executeWithoutResult(tx -> practicesPurge.deleteWorkspaceData(workspace.getId()));

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM feedback WHERE workspace_id=?", Long.class, workspace.getId()))
                .isZero();
    }

    private static String postKey(Asked asked) {
        return ConversationSlackReplies.replyKey(asked.question());
    }

    /** The line for the unconfirmed answers in {@link #CHANNEL}, from the first of their questions. */
    private static String unconfirmedAnswers(Asked first, int count) {
        return unconfirmedAnswers(CHANNEL, first, count);
    }

    private static String unconfirmedAnswers(String channel, Asked first, int count) {
        return "slack:" + TEAM + "/" + channel + "?after=" + first.slackTs() + "&answers=" + count;
    }

    /** The request as a pass leaves it whose reply step ended and whose next step failed. */
    private void settledReplies(UUID request) {
        jdbc.update(
                "UPDATE person_data_request SET completed_json=? WHERE id=?",
                mapper.writeValueAsString(
                        Map.of(SlackReplyDeletion.STORE, new PersonDataStoreReceipt(0, Instant.now(), administrator))),
                request);
    }

    private UUID previewId() {
        return personData.preview(administrator, developer, List.of()).request().getId();
    }

    /** The administrator's erasure request through the instance console's route. */
    private WebTestClient.ResponseSpec erase(UUID request, Map<String, Boolean> body) {
        return client.post()
                .uri("/admin/person-data/{id}/erase", request)
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + administrator))
                .bodyValue(body)
                .exchange();
    }

    private WebTestClient.ResponseSpec bothResolutions(UUID request) {
        return erase(request, Map.of("externalCopiesRemoved", true, "externalCopiesUnconfirmed", true));
    }

    /** The request's erasure facts: the one that admitted it, and those that a resume records under the request. */
    private List<String> erasureFacts(UUID request) {
        return jdbc
                .queryForList(
                        "SELECT refs::text FROM privacy_journal WHERE kind='PERSON_ERASED'"
                                + " AND (entry_id=? OR erasure_request_id=?)",
                        String.class,
                        request,
                        request)
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    /**
     * Runs a pass that asks for the deletes, the outbox, and the pass that decides. A pass that finds another reply in
     * its step leaves the ask to the next one.
     */
    private void finishErasure(UUID request) {
        for (int asks = 0; asks < 2; asks++) {
            personData.run(request);
            answerDeletes(request);
        }
        personData.run(request);
    }

    /**
     * Runs the request's deletes through the real adapter with Slack's answers from {@link #slack}, until none may run
     * again. The scheduled outbox runs the same actions against the test's real Slack port, which has no connection and
     * answers "not now", so only these answers decide an outcome.
     */
    private void answerDeletes(UUID request) {
        var answering = answering();
        await().atMost(Duration.ofSeconds(30)).until(() -> {
            for (String lane : openLanes(request)) {
                ActionTestSupport.due(jdbc, lane);
                ActionTestSupport.runLane(executor, jdbc, lane, answering);
            }
            return openLanes(request).isEmpty();
        });
    }

    /** The last time of a removal passes, and the outbox ends it. */
    private void expire(Asked asked, UUID request) {
        String key = postKey(asked);
        jdbc.update("UPDATE agent_action SET expires_at=now()-interval '1 second' WHERE idempotency_key=?", key);
        await().atMost(Duration.ofSeconds(30)).until(() -> {
            ActionTestSupport.due(jdbc, key);
            executor.runDue();
            return openLanes(request).isEmpty();
        });
    }

    /** The request's lanes whose delete may still run, in a stable order. */
    private List<String> openLanes(UUID request) {
        return jdbc
                .queryForList(
                        "SELECT DISTINCT a.lane_key FROM agent_action a JOIN person_data_reply_deletion r"
                                + " ON a.lane_key='slack_reply:'||substring(r.locator from 'question=(.{36})')"
                                + " WHERE r.request_id=? AND a.wanted='GONE' AND a.ended_at IS NULL ORDER BY a.lane_key",
                        String.class,
                        request)
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    /** The real adapter, with Slack's answers from {@link #slack}; "deleted" when none is left. */
    private ActionAdapter answering() {
        return SlackPostTestSupport.deleting(context, (workspaceId, locator, admitAtSend) -> {
            if (!admitAtSend.getAsBoolean()) return new SlackReplyDeletion.Outcome.Transient("not_admitted", null);
            deleted.add(locator);
            var answer = slack.poll();
            return answer == null ? new SlackReplyDeletion.Outcome.Deleted() : answer;
        });
    }

    /** Runs the due head of one lane once, with Slack's next answer. */
    private void answerLane(String lane) {
        var answering = answering();
        await().atMost(Duration.ofSeconds(30)).until(() -> {
            ActionTestSupport.due(jdbc, lane);
            return ActionTestSupport.runLane(executor, jdbc, lane, answering).isPresent();
        });
    }

    private long replyRecords(UUID request) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM person_data_reply_deletion WHERE request_id=?", Long.class, request));
    }

    /** The request of the developer's account deletion, which Hephaestus erases without an administrator. */
    private UUID accountDeletionRequest() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM person_data_request WHERE (scope_json::jsonb)->>'accountId'=?"
                        + " ORDER BY created_at DESC LIMIT 1",
                UUID.class,
                Long.toString(developer)));
    }

    private static String postedReply(String channel, Asked asked) {
        return "slack:" + TEAM + "/" + channel + "/" + asked.replyTs() + "?question=" + asked.question();
    }

    /** Runs the request's first delete that may still run, once, with Slack's next answer. */
    private void answerOnce(UUID request) {
        answerLane(openLanes(request).getFirst());
    }

    /** The developer deletes their account, and the request that waits for an administrator. */
    private UUID admitAccountDeletionThatWaitsForAnAdministrator() {
        client.delete()
                .uri("/user")
                .header("X-Confirm-Delete", Long.toString(developer))
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + developer))
                .exchange()
                .expectStatus()
                .isAccepted()
                .expectBody(Void.class);
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM person_data_request WHERE (scope_json::jsonb)->>'accountId'=?"
                        + " ORDER BY created_at DESC LIMIT 1",
                UUID.class,
                Long.toString(developer)));
    }

    private void assertComplete(UUID request) {
        var receipt = personData.get(request).request();
        assertThat(receipt.getState())
                .as("erasure failure: %s", receipt.getFailureCode())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    /** An answer of an earlier release that showed the developer's feedback and that Slack confirmed. */
    private Asked delivered() {
        return deliveredTo(developer, CHANNEL, developer);
    }

    /**
     * An answer to {@code owner} that showed feedback about each of {@code people}, as the upgrade leaves it: the copy
     * of each piece names the reply, and the owner has its location.
     */
    private Asked deliveredTo(long owner, String channel, long... people) {
        Asked asked = answered(owner, channel);
        for (long person : people)
            ConversationFeedbackRows.inSlack(
                    jdbc, workspace.getId(), person, WORDS, postedReply(channel, asked), person == owner);
        return asked;
    }

    /** An answer of an earlier release that showed the developer's feedback and that Slack did not confirm. */
    private Asked unconfirmed() {
        Asked asked = new Asked(UUID.randomUUID(), CHANNEL, nextSlackTs(), null);
        ConversationFeedbackRows.inSlack(
                jdbc,
                workspace.getId(),
                developer,
                WORDS,
                "slack:" + TEAM + "/" + CHANNEL + "?after=" + asked.slackTs() + "&question=" + asked.question(),
                false);
        return asked;
    }

    /** An answer without feedback that Slack confirmed. */
    private Asked answered(long owner, String channel) {
        String question = nextSlackTs();
        String reply = nextSlackTs();
        Asked asked = new Asked(UUID.randomUUID(), channel, question, reply);
        transactions.executeWithoutResult(_ -> locations.keepSlackAnswer(
                workspace.getId(),
                owner,
                asked.question(),
                SlackReplyDeletion.locator(
                        TEAM, channel, reply, asked.question().toString())));
        return asked;
    }

    /** An answer from before the send recorded its DM. The upgrade names the DM of that time. */
    private Asked upgradedWithoutADm() {
        Asked asked = new Asked(UUID.randomUUID(), CHANNEL, nextSlackTs(), nextSlackTs());
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "INSERT INTO feedback_copy_location(workspace_id,copy_id,locator,person_account_id) VALUES(?,?,?,?)",
                        workspace.getId(),
                        asked.question(),
                        postedReply(CHANNEL, asked) + SlackReplyDeletion.DM_UNRECORDED,
                        developer);
        return asked;
    }

    /** An answer to the developer whose send Slack has not answered yet, enqueued {@code age} ago. */
    private Asked sending(String channel, Duration age) {
        Asked asked = new Asked(UUID.randomUUID(), channel, nextSlackTs(), null);
        jdbc.update(
                """
                INSERT INTO agent_action(id,workspace_id,kind,lane_key,idempotency_key,delivery_key,state,payload,
                    subject_account_id,attempts,max_attempts,lease_epoch,leased_until,write_started_at,next_attempt_at,
                    created_at,updated_at, wanted, seen)
                VALUES (?,?,'SLACK_NOTICE',?,?,'v0:'||gen_random_uuid(),'EXECUTING',?::jsonb,?,1,8,1,
                    now()+interval '1 hour',now(),now(),now()-make_interval(secs=>?),now(),'PRESENT','UNKNOWN')
                """,
                asked.question(),
                workspace.getId(),
                sendKey(asked),
                sendKey(asked),
                payload(asked).toString(),
                developer,
                age.toSeconds());
        return asked;
    }

    private Asked confirmed(Asked asked) {
        String ts = nextSlackTs();
        var receipt =
                mapper.createObjectNode().put("channelId", asked.channel()).put("ts", ts);
        endSend(asked, new ActionResult.Done(receipt.toString(), ts));
        return new Asked(asked.question(), asked.channel(), asked.slackTs(), ts);
    }

    private void unanswered(Asked asked) {
        endSend(asked, new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
    }

    private void refused(Asked asked) {
        endSend(asked, new ActionResult.Failed(ActionStopReason.REJECTED));
    }

    /** Ends the send of {@link #sending} through the real outbox, whose owner keeps the location of the answer. */
    private void endSend(Asked asked, ActionResult result) {
        ActionTestSupport.record(
                context,
                new ActionAttempt(
                        asked.question(),
                        workspace.getId(),
                        SlackMessageAdapter.NOTICE,
                        sendKey(asked),
                        sendKey(asked),
                        payload(asked),
                        1,
                        1,
                        true,
                        false,
                        null,
                        _ -> false,
                        null),
                result);
        assertThat(jdbc.queryForObject(
                        "SELECT ended_at IS NOT NULL FROM agent_action WHERE id=?", Boolean.class, asked.question()))
                .isTrue();
    }

    private JsonNode payload(Asked asked) {
        var payload =
                mapper.createObjectNode().put("channelId", asked.channel()).put("messageTs", asked.slackTs());
        payload.putObject("mentor").put("team", TEAM);
        return payload;
    }

    private String sendKey(Asked asked) {
        return "slack_notice:" + workspace.getId() + ":" + TEAM + ":" + asked.channel() + ":" + asked.slackTs()
                + ":mentor:" + developer + ":1";
    }

    private String copyOf(Asked asked) {
        return Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT id FROM feedback_copy WHERE chat_locator=?",
                        UUID.class,
                        postedReply(asked.channel(), asked)))
                .toString();
    }

    /**
     * An answer in Slack.
     *
     * @param question the action of its send, or the question of an earlier release
     * @param slackTs the message that it answers
     */
    private record Asked(
            UUID question,
            String channel,
            String slackTs,
            @Nullable String replyTs) {}

    /** A second person in the workspace, by account. */
    private long teammate() {
        User mate = persistUser("copy-mate-" + UUID.randomUUID().toString().substring(0, 8));
        ensureMembership(workspace, mate, Membership.WorkspaceRole.MEMBER);
        return accountId(mate);
    }

    private static String nextSlackTs() {
        return "1700000000." + String.format("%06d", SLACK_TS.incrementAndGet());
    }
}
