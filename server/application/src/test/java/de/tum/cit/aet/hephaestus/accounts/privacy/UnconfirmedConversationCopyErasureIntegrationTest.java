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
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredPeople;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationHistoryRemoval;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLlmConfig;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRedaction;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationScopeFence;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackMessages;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackReplies;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnClaims;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TurnRuns;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnStarter;
import de.tum.cit.aet.hephaestus.mentor.feedback.ConversationFeedbackRows;
import de.tum.cit.aet.hephaestus.mentor.slack.conversation.SlackPostTestSupport;
import de.tum.cit.aet.hephaestus.reviews.adapter.PracticesWorkspacePurgeAdapter;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRetentionService;
import de.tum.cit.aet.hephaestus.testconfig.ConversationReceipts;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * A person's erasure admits a conversation copy that a receipt settled unconfirmed (#5440) or delivered (#5447). Its
 * words stay in Hephaestus, which the erasure redacts, unless a Slack turn that ended done posted a reply that may hold
 * them. Then the preview lists that reply in the DM it went to, and the erasure waits for an administrator to resolve
 * it: all removed, or at least one not confirmed gone. A workspace purge passes a settled copy too (#5449). A claim that
 * no receipt settled still refuses.
 */
class UnconfirmedConversationCopyErasureIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final ConversationLlmConfig ADMITTED = LlmCatalogTestFixtures.admittedConversationConfig();
    private static final String WORDS = "Pin the base image by digest in the release workflow.";
    private static final String TEAM = "T0CLAIMED";
    private static final String CHANNEL = "D0CLAIMED";
    private static final AtomicLong SLACK_TS = new AtomicLong();

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationTurnClaims claims;

    @Autowired
    private ConversationTurnCompletion completion;

    @Autowired
    private ConversationSlackMessages slackMessages;

    @Autowired
    private ConversationRedaction redaction;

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
    private OwnerScope owners;

    @Autowired
    private ConversationRepository conversationRows;

    @Autowired
    private ConversationScopeFence scopeFence;

    @Autowired
    private ConversationEntryRepository entryRows;

    @Autowired
    private ConversationTurnRepository turnRows;

    @Autowired
    private TurnRuns turnRuns;

    @Autowired
    private ApplicationEventPublisher events;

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
    private Conversation main;

    @BeforeEach
    void setUpDeveloperConversation() {
        User owner = persistUser("unconfirmed-copy-owner");
        workspace = createWorkspace("unconfirmed-copy", "Hephaestus", "unconfirmed-copy-org", AccountType.ORG, owner);
        User user = persistUser("unconfirmed-copy-developer");
        ensureMembership(workspace, user, Membership.WorkspaceRole.MEMBER);
        developer = accountId(user);
        administrator =
                Objects.requireNonNull(persistInstanceAdmin("Administrator").getId());
        main = conversations.findOrCreateMain(workspace.getId(), developer);
        conversations.bindSlackIdentity(workspace.getId(), main.getId(), TEAM, "U0CLAIMED", CHANNEL);
    }

    /** The answer stopped after it showed the feedback; nothing left Hephaestus. */
    @Test
    void shouldEraseAPersonWhoseAppAnswerStoppedAfterItShowedTheirFeedback() {
        Asked asked = ask(main, ConversationTurn.Surface.APP);
        UUID feedback = claimed(asked.turn());
        turns.stop(workspace.getId(), asked.turn().getId());
        end(asked.turn(), ConversationTurn.Status.STOPPED, showing(feedback));
        assertThat(settled(feedback)).isEqualTo("UNCONFIRMED/WRITE_STARTED/-");

        var preview = personData.preview(administrator, developer, List.of());
        assertThat(preview.externalDeliveries()).isEmpty();
        personData.requestErasure(preview.request().getId(), administrator, false, false);
        personData.run(preview.request().getId());

        assertComplete(preview.request().getId());
        assertThat(copies(feedback)).isZero();
        assertThat(unredactedAnswers(asked.turn()))
                .as("the step redacts the claimed turn (#5446)")
                .isZero();
    }

    /** The developer's own account deletion finishes, and waits for no instance admin. */
    @Test
    void shouldFinishTheDevelopersAccountDeletionWhenTheirAppAnswerStopped() {
        Asked asked = ask(main, ConversationTurn.Surface.APP);
        UUID feedback = claimed(asked.turn());
        turns.stop(workspace.getId(), asked.turn().getId());
        end(asked.turn(), ConversationTurn.Status.STOPPED, showing(feedback));
        assertThat(settled(feedback)).isEqualTo("UNCONFIRMED/WRITE_STARTED/-");

        assertThat(deletions.requestDeletion(developer)).isEqualTo(AccountDeletionAdmission.Finish.HEPHAESTUS);
        personData.eraseForAccount(developer);

        assertThat(accountRepository.findById(developer).orElseThrow().getStatus())
                .isEqualTo(Account.Status.DELETED);
        assertThat(copies(feedback)).isZero();
    }

    /** A failed Slack turn posts a failure notice without the feedback's words. */
    @Test
    void shouldKeepTheCopyOfAFailedSlackTurnInsideHephaestus() {
        Asked asked = ask(main, ConversationTurn.Surface.SLACK);
        UUID feedback = claimed(asked.turn());
        end(asked.turn(), ConversationTurn.Status.FAILED, showing(feedback));
        assertThat(settled(feedback)).isEqualTo("UNCONFIRMED/WRITE_STARTED/-");

        assertThat(personData.preview(administrator, developer, List.of()).externalDeliveries())
                .isEmpty();
    }

    /** Slack did not confirm the post: the reply, if Slack has it, is the first one after the question. */
    @Test
    void shouldListASlackReplyThatSlackDidNotConfirmAndEraseOnlyAfterItsRemoval() {
        Asked asked = ask(main, ConversationTurn.Surface.SLACK);
        UUID feedback = claimed(asked.turn());
        end(asked.turn(), ConversationTurn.Status.DONE, showing(feedback));
        completion.recordUncertain(workspace.getId(), asked.turn().getId());
        assertThat(settled(feedback)).isEqualTo("UNCONFIRMED/WRITE_STARTED/-");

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
        assertThat(unredactedAnswers(asked.turn())).isZero();
    }

    /** The teammate deleted the question, which forgets the post's outbox row; the reply can still be in Slack. */
    @Test
    void shouldKeepListingAnUnconfirmedSlackReplyAfterTheQuestionIsDeleted() {
        Asked asked = ask(main, ConversationTurn.Surface.SLACK);
        UUID feedback = claimed(asked.turn());
        end(asked.turn(), ConversationTurn.Status.DONE, showing(feedback));
        completion.recordUncertain(workspace.getId(), asked.turn().getId());
        redaction.redact(List.of(asked.question()));

        assertThat(personData.preview(administrator, developer, List.of()).externalDeliveries())
                .extracting(ExternalDelivery::locator)
                .containsExactly("slack:" + TEAM + "/" + CHANNEL + "?after=" + asked.slackTs() + "&question="
                        + asked.question());
    }

    /** In a thread, the reply follows the question in that thread. */
    @Test
    void shouldNameTheThreadOfAnUnconfirmedSlackReplyToAThreadedQuestion() {
        Asked root = ask(main, ConversationTurn.Surface.SLACK);
        end(root.turn(), ConversationTurn.Status.DONE, List.of(answer("The image is pinned.")));
        UUID rootAnswer = answers(root.turn()).getFirst();
        String rootTs = nextSlackTs();
        slackMessages.link(workspace.getId(), rootAnswer, rootTs);
        Conversation thread = conversations.openThread(workspace.getId(), rootAnswer);
        Asked asked = ask(thread, ConversationTurn.Surface.SLACK);
        UUID feedback = claimed(asked.turn());
        end(asked.turn(), ConversationTurn.Status.DONE, showing(feedback));
        completion.recordUncertain(workspace.getId(), asked.turn().getId());

        assertThat(personData.preview(administrator, developer, List.of()).externalDeliveries())
                .extracting(ExternalDelivery::locator)
                .containsExactly("slack:" + TEAM + "/" + CHANNEL + "?after=" + asked.slackTs() + "&thread=" + rootTs
                        + "&question=" + asked.question());
    }

    /**
     * #5447 C1 row 10: Slack showed part of the feedback, so the reply is in Slack. Hephaestus deletes it, and the
     * developer's account deletion finishes without an administrator.
     */
    @Test
    void shouldDeleteAPartlyShownSlackReplyAndFinishTheAccountDeletionWithoutAnAdministrator() {
        Asked asked = ask(main, ConversationTurn.Surface.SLACK);
        UUID feedback = claimed(asked.turn());
        end(asked.turn(), ConversationTurn.Status.DONE, showing(feedback));
        String replyTs = nextSlackTs();
        slackMessages.link(workspace.getId(), answers(asked.turn()).getFirst(), replyTs);
        completion.recordDelivery(workspace.getId(), asked.turn().getId(), Set.of(), Set.of(feedback));
        assertThat(settled(feedback)).isEqualTo("UNCONFIRMED/WRITE_STARTED/-");
        String reply = "slack:" + TEAM + "/" + CHANNEL + "/" + replyTs + "?question=" + asked.question()
                + SlackReplyDeletion.DM_UNRECORDED;

        assertThat(deletions.requestDeletion(developer)).isEqualTo(AccountDeletionAdmission.Finish.HEPHAESTUS);
        UUID request = accountDeletionRequest();
        finishErasure(request);

        assertComplete(request);
        assertThat(deleted).containsExactly(reply);
    }

    /**
     * The developer linked another Slack account after the reply, which rebinds the conversation to a new DM. The locator
     * names the DM of now and the question that the reply carries as metadata, so the runbook can find the reply in the
     * earlier DM.
     */
    @Test
    void shouldNameTheQuestionOfAPostedReplyAfterTheDeveloperLinksAnotherSlackAccount() {
        Asked asked = ask(main, ConversationTurn.Surface.SLACK);
        UUID feedback = claimed(asked.turn());
        end(asked.turn(), ConversationTurn.Status.DONE, showing(feedback));
        String replyTs = nextSlackTs();
        slackMessages.link(workspace.getId(), answers(asked.turn()).getFirst(), replyTs);
        completion.recordDelivery(workspace.getId(), asked.turn().getId(), Set.of(), Set.of(feedback));
        conversations.bindSlackIdentity(workspace.getId(), main.getId(), TEAM, "U0RELINKED", "D0RELINKED");

        assertThat(personData.preview(administrator, developer, List.of()).copies())
                .extracting(ListedCopy::locator)
                .containsExactly("slack:" + TEAM + "/D0RELINKED/" + replyTs + "?question=" + asked.question()
                        + SlackReplyDeletion.DM_UNRECORDED);
    }

    /**
     * #5447 C1 rows 1, 2 and 17: a delivered Slack reply showed the feedback. The erasure needs no resolution for it:
     * it deletes the reply through the outbox, waits for Slack's answer, and completes. The delete is the wish on the
     * action of the reply. It names no account or recipient, so the erasure leaves it alone, and a second pass asks for
     * nothing new.
     */
    @Test
    void shouldDeleteAListedReplyBeforeTheErasureCompletes() {
        Asked asked = delivered(main);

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
        assertThat(unredactedAnswers(asked.turn())).isZero();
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
        long mate = teammate("D0RETAINED");
        Asked asked = deliveredTo(conversations.findOrCreateMain(workspace.getId(), mate), "D0RETAINED", developer);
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
     * #5447 A1: a Slack answer in a teammate's DM showed feedback about the developer, and Slack confirmed the post. The
     * erasure names the reply in that DM, by the timestamp Slack confirmed.
     */
    @Test
    void shouldListAPostedSlackReplyInATeammatesDmThatShowedTheDevelopersFeedback() {
        User teammate = persistUser("unconfirmed-copy-teammate");
        ensureMembership(workspace, teammate, Membership.WorkspaceRole.MEMBER);
        Conversation theirs = conversations.findOrCreateMain(workspace.getId(), accountId(teammate));
        conversations.bindSlackIdentity(workspace.getId(), theirs.getId(), TEAM, "U0TEAMMATE", "D0TEAMMATE");
        Asked asked = ask(theirs, ConversationTurn.Surface.SLACK);
        UUID feedback = claimed(asked.turn());
        sentTo(asked, "D0TEAMMATE");
        end(asked.turn(), ConversationTurn.Status.DONE, showing(feedback));
        String replyTs = nextSlackTs();
        slackMessages.link(workspace.getId(), answers(asked.turn()).getFirst(), replyTs);
        completion.recordDelivery(workspace.getId(), asked.turn().getId(), Set.of(feedback), Set.of());

        assertThat(personData.preview(administrator, developer, List.of()).copies())
                .extracting(ListedCopy::locator)
                .containsExactly("slack:" + TEAM + "/D0TEAMMATE/" + replyTs + "?question=" + asked.question());
    }

    /**
     * #5447 C1 rows 10 and 26: the developer's own account deletion waits while Hephaestus deletes the reply. The
     * deletion job returns normally while it waits, so the hourly sweep counts no failure.
     */
    @Test
    void shouldFinishTheAccountDeletionAfterHephaestusDeletesTheDeliveredReply() {
        Asked asked = delivered(main);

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
     * #5447 A4 and A12: the reply went to the DM recorded before its send. A relink since moves the conversation to a
     * new DM, and the locator still names the DM that holds the reply, for a delivered and an unconfirmed reply. The
     * unconfirmed one is also in the line of its DM (#5842).
     */
    @Test
    void shouldNameTheDmThatTheReplyWentToAfterTheDeveloperLinksAnotherSlackAccount() {
        Asked posted = delivered(main);
        Asked unconfirmed = ask(main, ConversationTurn.Surface.SLACK);
        UUID feedback = claimed(unconfirmed.turn());
        sentTo(unconfirmed, CHANNEL);
        end(unconfirmed.turn(), ConversationTurn.Status.DONE, showing(feedback));
        completion.recordUncertain(workspace.getId(), unconfirmed.turn().getId());
        conversations.bindSlackIdentity(workspace.getId(), main.getId(), TEAM, "U0RELINKED", "D0RELINKED");

        assertThat(personData.preview(administrator, developer, List.of()).copies())
                .extracting(ListedCopy::locator)
                .containsExactlyInAnyOrder(
                        postedReply(CHANNEL, posted),
                        "slack:" + TEAM + "/" + CHANNEL + "?after=" + unconfirmed.slackTs() + "&question="
                                + unconfirmed.question(),
                        unconfirmedAnswers(unconfirmed, 1));
    }

    /** #5447 A13: a disconnect clears the conversation's DM, and the recorded DM still names the reply. */
    @Test
    void shouldNameTheRecordedDmOfADeliveredReplyAfterTheConversationsDmIsCleared() {
        Asked asked = delivered(main);
        conversations.clearSlackIdentities(workspace.getId());

        assertThat(personData.preview(administrator, developer, List.of()).copies())
                .extracting(ListedCopy::locator)
                .containsExactly(postedReply(CHANNEL, asked));
    }

    /** #5447 A7: an answer delivered in the app showed the feedback inside Hephaestus only, which the erasure redacts. */
    @Test
    void shouldKeepADeliveredAppAnswerInsideHephaestus() {
        Asked asked = ask(main, ConversationTurn.Surface.APP);
        UUID feedback = claimed(asked.turn());
        end(asked.turn(), ConversationTurn.Status.DONE, showing(feedback));
        completion.recordDelivery(workspace.getId(), asked.turn().getId(), Set.of(feedback), Set.of());

        var preview = personData.preview(administrator, developer, List.of());
        assertThat(preview.externalDeliveries()).isEmpty();
        personData.requestErasure(preview.request().getId(), administrator, false, false);
        personData.run(preview.request().getId());

        assertComplete(preview.request().getId());
    }

    /**
     * #5447 A14: an administrator who could not confirm that the reply is gone finishes the erasure. The journal records
     * that a copy is not confirmed gone, never that it was removed, so recovery replays what happened.
     */
    @Test
    void shouldFinishAnErasureWhoseListedReplyIsNotConfirmedGoneAndRecordItSo() {
        unconfirmed(main);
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
        unconfirmed(main);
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
        unconfirmed(main);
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
        Asked asked = unconfirmed(main);
        UUID request = previewId();
        Account.Status before =
                accountRepository.findById(developer).orElseThrow().getStatus();

        bothResolutions(request).expectStatus().isBadRequest().expectBody(Void.class);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.PREVIEW);
        assertThat(erasureFacts(request)).isEmpty();
        assertThat(unredactedAnswers(asked.turn())).isOne();
        assertThat(accountRepository.findById(developer).orElseThrow().getStatus())
                .isEqualTo(before);
    }

    /** #5447 B2-4: a stopped account deletion refuses both resolutions and stays stopped. */
    @Test
    void shouldRefuseBothResolutionsForAStoppedAccountDeletion() {
        unconfirmed(main);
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
        unconfirmed(main);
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
        unconfirmed(main);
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
        Asked asked = delivered(main);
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
        Asked asked = delivered(main);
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
        Asked asked = delivered(main);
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
        Asked asked = delivered(main);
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
        unconfirmed(main);
        Asked posted = delivered(main);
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
        Asked first = delivered(main);
        Asked later = delivered(main);
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        String laterCopy = Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT id FROM feedback_copy WHERE conversation_turn_id=?",
                        UUID.class,
                        later.turn().getId()))
                .toString();
        dropFromSelection(request, "feedback_copy", "id", laterCopy);
        dropFromSelection(request, SlackReplyDeletion.STORE, "locator", postedReply(CHANNEL, later));
        // The person's own answer lists the reply too, so the answer leaves that selection with it.
        String laterAnswer = Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT id FROM conversation_entry WHERE turn_id=? AND kind='ANSWER'",
                        UUID.class,
                        later.turn().getId()))
                .toString();
        dropFromSelection(request, "conversation_entry", "id", laterAnswer);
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
        delivered(main);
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
        unconfirmed(main);
        Asked posted = delivered(main);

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
        Asked asked = delivered(main);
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
        Asked asked = delivered(main);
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
        Asked asked = delivered(main);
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
        Asked asked = delivered(main);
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
        Asked failed = delivered(main);
        Asked pending = delivered(main);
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
        delivered(main);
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

    /**
     * The author deleted the question, and its removal has not started. The erasure takes it over on the same action, so
     * the removal no longer names the account and has the erasure's last time.
     */
    @Test
    void shouldTakeOverTheRemovalOfADeletedQuestionThatWaits() {
        Asked asked = delivered(main);
        action(asked, developer, Duration.ZERO, "GONE");
        jdbc.update(
                "UPDATE agent_action SET state='ADMITTED',leased_until=NULL,write_started_at=NULL,seen='NOTHING',"
                        + "next_attempt_at=now()+interval '1 hour' WHERE idempotency_key=?",
                postKey(asked));
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        personData.run(request);

        assertThat(removal(asked))
                .containsEntry("state", "ADMITTED")
                .containsEntry("wanted_revision", 2)
                .containsEntry("subject_account_id", null)
                .containsEntry("erased", postedReply(CHANNEL, asked));
        finishErasure(request);

        assertComplete(request);
        assertThat(deleted).containsExactly(postedReply(CHANNEL, asked));
    }

    /** An attempt of that removal runs. It ends first, and the next pass asks with the locator of the erasure. */
    @Test
    void shouldLeaveARunningRemovalOfADeletedQuestionToItsEnd() {
        Asked asked = delivered(main);
        action(asked, developer, Duration.ZERO, "GONE");
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        personData.run(request);

        assertThat(removal(asked)).containsEntry("state", "EXECUTING").containsEntry("wanted_revision", 1);
        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.ERASING);

        endPost(asked, "FAILED", "REJECTED");
        finishErasure(request);

        assertComplete(request);
        assertThat(deleted).containsExactly(postedReply(CHANNEL, asked));
    }

    /** The end of that attempt commits while the erasure asks. The ask waits for it, so it does not miss its turn. */
    @Test
    void shouldAskForTheRemovalAfterTheEndThatItMeets() throws Exception {
        Asked asked = delivered(main);
        action(asked, developer, Duration.ZERO, "GONE");
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        personData.run(request);
        // Only the ask, because an erasure starts no step while an earlier transaction is open.
        var ending = HeldTransaction.holdIn(transactions, jdbc, () -> endPost(asked, "FAILED", "REJECTED"));

        var ask = CompletableFuture.runAsync(() -> replyDeletions.remove(request), Thread::startVirtualThread);
        ending.commitAfter(ask);
        ask.join();

        assertThat(removal(asked)).containsEntry("state", "ADMITTED").containsEntry("wanted_revision", 2);
        finishErasure(request);
        assertComplete(request);
        assertThat(deleted).containsExactly(postedReply(CHANNEL, asked));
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
        long mate = teammate("D0SECOND");
        delivered(main);
        deliveredTo(conversations.findOrCreateMain(workspace.getId(), mate), "D0SECOND", developer);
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
        long mate = teammate("D0TEAMMATE");
        Asked own = delivered(main);
        Conversation theirs = conversations.findOrCreateMain(workspace.getId(), mate);
        Asked other = deliveredTo(theirs, "D0TEAMMATE", developer);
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
        Asked asked = delivered(main);
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        personData.run(request);
        jdbc.update(
                "DELETE FROM feedback WHERE workspace_id=? AND id IN (SELECT feedback_id FROM feedback_copy"
                        + " WHERE conversation_turn_id=?)",
                workspace.getId(),
                asked.turn().getId());

        answerDeletes(request);
        personData.run(request);

        var stopped = personData.get(request);
        assertThat(stopped.request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.copies())
                .containsExactly(
                        new ListedCopy(workspace.getId(), postedReply(CHANNEL, asked), CopyHandler.DELETE_FAILED));
    }

    /**
     * #5447 C1 row 22: a reply from before the recorded DM names the conversation's DM of the time. A disconnect clears
     * that DM during the wait, and the delete still reaches the reply by the locator that the erasure froze.
     */
    @Test
    void shouldDeleteByTheFrozenLocatorAfterADisconnectClearsTheDm() {
        Asked asked = deliveredTo(main, null, developer);
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        personData.run(request);
        conversations.clearSlackIdentities(workspace.getId());

        answerDeletes(request);
        personData.run(request);

        assertComplete(request);
        assertThat(deleted).containsExactly(postedReply(CHANNEL, asked) + SlackReplyDeletion.DM_UNRECORDED);
    }

    /**
     * #5447 C1 row 29: each erasure has its own lane. A delete that keeps saying "not now" holds back no other
     * request's delete in the same workspace.
     */
    @Test
    void shouldNotHoldAnotherRequestsDeleteBehindOneThatWaits() {
        long mate = teammate("D0WAITING");
        delivered(main);
        Conversation theirs = conversations.findOrCreateMain(workspace.getId(), mate);
        deliveredTo(theirs, "D0WAITING", mate);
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
        long mate = teammate("D0SHARED");
        Asked shared = deliveredTo(main, CHANNEL, developer, mate);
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
        long mate = teammate("D0SHARED");
        Asked shared = deliveredTo(main, CHANNEL, developer, mate);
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

    /**
     * #6793: the developer's erasure deleted the answer that showed a teammate's feedback, so the teammate's settled
     * copy names no Slack reply any more, and nothing can settle it. It keeps no Resume from starting.
     */
    @Test
    void shouldResumeAfterANewCopyWhenAnotherErasureDeletedASettledAnswer() {
        long mate = teammate("D0SHARED");
        deliveredTo(main, CHANNEL, developer, mate);
        Asked onItsWay = ended(conversations.findOrCreateMain(workspace.getId(), mate), "D0SHARED");
        post(onItsWay, mate, Duration.ZERO);
        UUID first = previewId();
        UUID second =
                personData.preview(administrator, mate, List.of()).request().getId();
        personData.requestErasure(first, administrator, false, false);
        personData.requestErasure(second, administrator, false, false);
        finishErasure(first);
        assertComplete(first);
        endPost(onItsWay, "UNCERTAIN", "WRITE_UNCONFIRMED");
        personData.run(second);
        var stopped = personData.get(second).request();
        assertThat(stopped.getFailureCode()).isEqualTo(PersonDataService.WAITING_FOR_ADMINISTRATOR);
        assertThat(stopped.getCompletedJson()).as("no store has a receipt").isEqualTo("{}");

        personData.requestErasure(second, administrator, false, true);
        finishErasure(second);

        assertComplete(second);
    }

    /** #6793: such a copy does not stop an admission either, because no Resume could end that stop. */
    @Test
    void shouldAdmitAnErasureAfterAnotherErasureDeletedASettledAnswer() {
        long mate = teammate("D0SHARED");
        deliveredTo(main, CHANNEL, developer, mate);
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
     * A lost attempt posted nothing, so its copy names no reply. The retry's reply is an answer in the developer's own
     * DM, which the erasure deletes (#5842).
     */
    @Test
    void shouldKeepALostAttemptsCopyInsideHephaestusWhenTheRetryPostsAReply() {
        Asked asked = ask(main, ConversationTurn.Surface.SLACK);
        UUID feedback = claimed(asked.turn());
        ConversationTurnService.LostAttempt lost = transactions.execute(
                tx -> turns.requeueRunning(workspace.getId(), main.getId()).orElseThrow());
        assertThat(Objects.requireNonNull(lost).attempt())
                .isEqualTo(asked.turn().getAttempt());
        assertThat(settled(feedback)).isEqualTo("UNCONFIRMED/WRITE_STARTED/-");
        ConversationTurn retry = claims.claimNext().orElseThrow();
        admit(retry);
        end(retry, ConversationTurn.Status.DONE, List.of(answer("The image is pinned.")));
        String replyTs = nextSlackTs();
        slackMessages.link(workspace.getId(), answers(retry).getFirst(), replyTs);
        completion.recordDelivery(workspace.getId(), retry.getId(), Set.of(), Set.of());

        assertThat(personData.preview(administrator, developer, List.of()).copies())
                .containsExactly(new ListedCopy(
                        workspace.getId(),
                        "slack:" + TEAM + "/" + CHANNEL + "/" + replyTs + "?question=" + asked.question()
                                + SlackReplyDeletion.DM_UNRECORDED,
                        CopyHandler.HEPHAESTUS));
    }

    /**
     * #5842: the erasure deletes each answer in the person's own DM that Slack confirmed: one that showed no feedback,
     * one in a thread, and one whose words are redacted. An answer in a teammate's DM that showed nothing about the
     * person stays.
     */
    @Test
    void shouldDeleteEveryConfirmedAnswerInThePersonsOwnDm() {
        Asked plain = answered(main, CHANNEL);
        Conversation thread = conversations.openThread(
                workspace.getId(), answers(plain.turn()).getFirst());
        Asked threaded = answered(thread, CHANNEL);
        Asked redacted = answered(main, CHANNEL);
        redaction.redact(List.of(redacted.question()));
        long mate = teammate("D0UNRELATED");
        answered(conversations.findOrCreateMain(workspace.getId(), mate), "D0UNRELATED");

        var preview = personData.preview(administrator, developer, List.of());
        assertThat(preview.externalDeliveries()).isEmpty();
        assertThat(preview.copies())
                .containsExactlyInAnyOrder(
                        new ListedCopy(workspace.getId(), postedReply(CHANNEL, plain), CopyHandler.HEPHAESTUS),
                        new ListedCopy(workspace.getId(), postedReply(CHANNEL, threaded), CopyHandler.HEPHAESTUS),
                        new ListedCopy(workspace.getId(), postedReply(CHANNEL, redacted), CopyHandler.HEPHAESTUS));
        UUID request = preview.request().getId();
        personData.requestErasure(request, administrator, false, false);
        finishErasure(request);

        assertComplete(request);
        assertThat(deleted)
                .containsExactlyInAnyOrder(
                        postedReply(CHANNEL, plain), postedReply(CHANNEL, threaded), postedReply(CHANNEL, redacted));
    }

    @Test
    void shouldListTheDmOfASelectedFeedbackCopyAlongsideItsReceipt() {
        long mate = teammate("D0OTHER");
        Asked asked = deliveredTo(conversations.findOrCreateMain(workspace.getId(), mate), "D0OTHER", developer);
        action(asked, mate, Duration.ZERO, "PRESENT", "REPEATED");
        endPost(asked, "DONE", "COMPLETED");

        assertThat(personData.preview(administrator, developer, List.of()).copies())
                .containsExactlyInAnyOrder(
                        new ListedCopy(workspace.getId(), postedReply("D0OTHER", asked), CopyHandler.HEPHAESTUS),
                        new ListedCopy(
                                workspace.getId(),
                                "slack:" + TEAM + "/D0OTHER?after=" + asked.slackTs() + "&answers=1",
                                CopyHandler.ADMINISTRATOR));
    }

    @Test
    void shouldSelectTheDmOnResumeAfterTheOutboxDeletesTheNamedMessage() {
        long mate = teammate("D0OTHER");
        Asked asked = deliveredTo(conversations.findOrCreateMain(workspace.getId(), mate), "D0OTHER", developer);
        String line = "slack:" + TEAM + "/D0OTHER?after=" + asked.slackTs() + "&answers=1";
        action(asked, mate, Duration.ZERO, "PRESENT", "REPEATED");
        endPost(asked, "DONE", "COMPLETED");
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, true);
        personData.run(request);
        answerDeletes(request);
        assertThat(deleted).containsExactly(postedReply("D0OTHER", asked));

        // An earlier release froze only the receipt. The teammate's conversation is outside this account's selection.
        dropFromSelection(request, SlackReplyDeletion.STORE, "locator", line);
        jdbc.update(
                "UPDATE person_data_request SET state='FAILED',failure_code='SELECTION_INCOMPLETE' WHERE id=?",
                request);
        var stopped = personData.get(request);
        assertThat(stopped.request().getSelectedAgainAt()).isNotNull();
        assertThat(stopped.request().getListedCopiesJson()).isNull();
        assertThat(stopped.copies()).extracting(ListedCopy::locator).doesNotContain(line);

        assertThatThrownBy(() -> personData.requestErasure(request, administrator, false, true))
                .isInstanceOf(ExternalCopiesFoundOnResume.class)
                .hasMessageContaining(line);
        assertThat(personData.get(request).copies())
                .contains(new ListedCopy(workspace.getId(), line, CopyHandler.ADMINISTRATOR));

        personData.requestErasure(request, administrator, false, true);
        finishErasure(request);
        assertComplete(request);
    }

    @Test
    void shouldListOnlyTheReceiptWhileTheRemovalWaitsForAnotherAttempt() {
        Asked asked = answered(main, CHANNEL);
        action(asked, developer, Duration.ZERO, "GONE");
        jdbc.update(
                "UPDATE agent_action SET state='ADMITTED',leased_until=NULL,write_started_at=NULL,"
                        + "next_attempt_at=now()+interval '1 hour' WHERE idempotency_key=?",
                postKey(asked));

        assertThat(personData.preview(administrator, developer, List.of()).copies())
                .containsExactly(
                        new ListedCopy(workspace.getId(), postedReply(CHANNEL, asked), CopyHandler.HEPHAESTUS));
    }

    @Test
    void shouldKeepTheDmInTheListAfterARemovalByKey() {
        Asked asked = ended(main, CHANNEL);
        action(asked, developer, Duration.ZERO, "GONE", "REPEATED");
        endPost(asked, "DONE", "COMPLETED");

        assertThat(personData.preview(administrator, developer, List.of()).copies())
                .containsExactly(
                        new ListedCopy(workspace.getId(), unconfirmedAnswers(asked, 1), CopyHandler.ADMINISTRATOR));
    }

    /** #5842: Slack refuses to delete an answer, so the erasure lists it until the administrator resolves it. */
    @Test
    void shouldListAnOwnAnswerThatSlackDoesNotDelete() {
        slack.add(new SlackReplyDeletion.Outcome.NotDeletable("token_revoked"));
        Asked plain = answered(main, CHANNEL);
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

    /** #5842: a disconnect clears the conversation's DM, and the DM that the send recorded still reaches the answer. */
    @Test
    void shouldDeleteAnOwnAnswerByItsRecordedDmAfterADisconnect() {
        Asked plain = answered(main, CHANNEL);
        conversations.clearSlackIdentities(workspace.getId());
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        finishErasure(request);

        assertComplete(request);
        assertThat(deleted).containsExactly(postedReply(CHANNEL, plain));
    }

    /** #5842: an answer from before the recorded DM names no message after a disconnect: the administrator gets it. */
    @Test
    void shouldListAnOwnAnswerWhoseDmADisconnectCleared() {
        answered(main, null);
        conversations.clearSlackIdentities(workspace.getId());

        var preview = personData.preview(administrator, developer, List.of());

        assertThat(preview.copies())
                .containsExactly(new ListedCopy(
                        workspace.getId(), "slack:conversation/" + main.getId(), CopyHandler.ADMINISTRATOR));
        UUID request = preview.request().getId();
        assertThatThrownBy(() -> personData.requestErasure(request, administrator, false, false))
                .isInstanceOf(ResponseStatusException.class);
        personData.requestErasure(request, administrator, false, true);
        personData.run(request);
        assertComplete(request);
        assertThat(deleted).isEmpty();
    }

    /** #5842: Slack confirms an answer after the preview froze the replies, before or after the admission. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldDeleteAnOwnAnswerThatSlackConfirmsAfterThePreview(boolean beforeTheAdmission) {
        Asked underWay = ended(main, CHANNEL);
        post(underWay, Duration.ZERO);
        UUID request = previewId();
        Asked plain;
        if (beforeTheAdmission) {
            plain = confirmed(underWay);
            endPost(underWay, "DONE", "COMPLETED");
            personData.requestErasure(request, administrator, false, false);
        } else {
            personData.requestErasure(request, administrator, false, false);
            plain = confirmed(underWay);
            endPost(underWay, "DONE", "COMPLETED");
        }
        finishErasure(request);

        assertComplete(request);
        assertThat(deleted).containsExactly(postedReply(CHANNEL, plain));
    }

    /** #5842: the erasure waits while an answer is on its way, and deletes it once Slack confirms it. */
    @Test
    void shouldWaitForAnAnswerOnItsWayAndDeleteItWhenSlackConfirmsIt() {
        Asked onItsWay = ended(main, CHANNEL);
        post(onItsWay, Duration.ZERO);
        UUID request = previewId();
        assertThat(personData.get(request).copies()).isEmpty();
        personData.requestErasure(request, administrator, false, false);

        personData.run(request);

        var waiting = personData.get(request).request();
        assertThat(waiting.getState()).isEqualTo(PersonDataRequest.State.ERASING);
        assertThat(waiting.getWaitingFor()).isEqualTo(PersonDataRequest.WaitingFor.SLACK_REPLY_DELETION);
        assertThat(unredactedAnswers(onItsWay.turn())).isOne();

        Asked sent = confirmed(onItsWay);
        endPost(onItsWay, "DONE", "COMPLETED");
        finishErasure(request);

        assertComplete(request);
        assertThat(deleted).containsExactly(postedReply(CHANNEL, sent));
    }

    /** #5842: Slack never confirmed an answer that was on its way at the admission, so the administrator gets it. */
    @Test
    void shouldStopForAnAnswerOnItsWayThatSlackNeverConfirms() {
        Asked onItsWay = ended(main, CHANNEL);
        post(onItsWay, Duration.ZERO);
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        personData.run(request);

        endPost(onItsWay, "UNCERTAIN", "WRITE_UNCONFIRMED");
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
        Asked earlier = ended(main, CHANNEL);
        post(earlier, Duration.ofHours(2));
        endPost(earlier, "UNCERTAIN", "WRITE_UNCONFIRMED");
        Asked onItsWay = ended(main, CHANNEL);
        post(onItsWay, Duration.ZERO);
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, true);

        personData.run(request);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.ERASING);
        assertThat(personData.get(request).copies())
                .containsExactly(
                        new ListedCopy(workspace.getId(), unconfirmedAnswers(earlier, 1), CopyHandler.ADMINISTRATOR));

        endPost(onItsWay, "UNCERTAIN", "WRITE_UNCONFIRMED");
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
            earlier = ended(main, CHANNEL);
            post(earlier, Duration.ofHours(2));
            endPost(earlier, "UNCERTAIN", "WRITE_UNCONFIRMED");
        }
        Asked onItsWay = ended(main, CHANNEL);
        post(onItsWay, Duration.ZERO);
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, confirmedLine);
        endPost(onItsWay, "UNCERTAIN", "WRITE_UNCONFIRMED");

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
            earlier = ended(main, CHANNEL);
            post(earlier, Duration.ofHours(2));
            endPost(earlier, "UNCERTAIN", "WRITE_UNCONFIRMED");
        }
        Asked onItsWay = ended(main, CHANNEL);
        post(onItsWay, Duration.ZERO);
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, confirmedLine);
        personData.run(request);
        assertThat(personData.get(request).request().getWaitingFor())
                .isEqualTo(PersonDataRequest.WaitingFor.SLACK_REPLY_DELETION);
        jdbc.update(
                "UPDATE person_data_request SET selections_json=(selections_json::jsonb - 'agent_run')::text WHERE id=?",
                request);
        endPost(onItsWay, "UNCERTAIN", "WRITE_UNCONFIRMED");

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
        Asked earlier = ended(main, CHANNEL);
        post(earlier, Duration.ofHours(2));
        endPost(earlier, "UNCERTAIN", "WRITE_UNCONFIRMED");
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

    /** Once the reply step has passed, the reply store freezes no new line, so a Resume does not stop for one again. */
    @Test
    void shouldNotStopAResumeForALineAfterTheReplyStepPassed() {
        var stopped = stoppedAfterItSelectedAgain(false);
        settledReplies(stopped.request());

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
            earlier = ended(main, CHANNEL);
            post(earlier, Duration.ofHours(2));
            endPost(earlier, "UNCERTAIN", "WRITE_UNCONFIRMED");
        }
        Asked later = ended(main, CHANNEL);
        post(later, Duration.ofHours(1));
        endPost(later, "UNCERTAIN", "WRITE_UNCONFIRMED");
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, true);
        var stopped =
                new Stopped(request, earlier == null ? unconfirmedAnswers(later, 1) : unconfirmedAnswers(earlier, 2));
        dropFromSelection(request, SlackReplyDeletion.STORE, "locator", stopped.line());
        dropFromSelection(
                request,
                "conversation_entry",
                "id",
                answers(later.turn()).getFirst().toString());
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
            earlier = ended(main, CHANNEL);
            post(earlier, Duration.ofHours(2));
            endPost(earlier, "UNCERTAIN", "WRITE_UNCONFIRMED");
        }
        Asked onItsWay = ended(main, CHANNEL);
        post(onItsWay, Duration.ZERO);
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, confirmedLine);
        personData.run(request);
        assertThat(personData.get(request).request().getSelectedAgainAt()).isNotNull();
        jdbc.update(
                "UPDATE person_data_request SET state='FAILED',failure_code='STORE_ERASURE_FAILED',waiting_for=NULL,"
                        + "waiting_since=NULL,next_check_at=NULL WHERE id=?",
                request);
        endPost(onItsWay, "UNCERTAIN", "WRITE_UNCONFIRMED");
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
        Asked onItsWay = ended(main, CHANNEL);
        post(onItsWay, Duration.ZERO);
        UUID request = previewId();
        endPost(onItsWay, "UNCERTAIN", "WRITE_UNCONFIRMED");

        assertThatThrownBy(() -> personData.requestErasure(request, administrator, false, false))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode().value()).isEqualTo(409));

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.PREVIEW);
        assertThat(personData.preview(administrator, developer, List.of()).copies())
                .extracting(ListedCopy::locator)
                .containsExactly(unconfirmedAnswers(onItsWay, 1));
    }

    @Test
    void shouldListAnUpgradedAnswerWhileItWaitsForRestore() {
        assertListedBeforeWrite(2, true);
    }

    @Test
    void shouldListAFirstPostWhileItWaitsForRestore() {
        assertListedBeforeWrite(0, true);
    }

    @Test
    void shouldListAnUpgradedAnswerWhileTheNextAttemptHoldsItWithoutAMark() {
        assertListedBeforeWrite(3, false);
    }

    private void assertListedBeforeWrite(int epoch, boolean pendingCheck) {
        Asked asked = ended(main, CHANNEL);
        jdbc.update(
                """
                INSERT INTO agent_action(id, workspace_id, kind, lane_key, idempotency_key, delivery_key, state, payload,
                    subject_account_id, attempts, max_attempts, lease_epoch, leased_until, next_attempt_at, created_at,
                    updated_at, wanted, seen, slack_retry_block, restore_barrier_at, restore_outcome, check_after)
                SELECT uuidv7(), ?, 'SLACK_POST', ?, ?, 'slack:v1:' || gen_random_uuid(),
                    CASE WHEN pending THEN 'ADMITTED' ELSE 'EXECUTING' END,
                    jsonb_build_object('entryId', ?::text, 'turnId', ?::text, 'reply', jsonb_build_object('kind', 'ANSWER')),
                    ?, epoch, 3, epoch, CASE WHEN NOT pending THEN now() + interval '1 hour' END, now(), now(), now(),
                    'PRESENT', CASE WHEN epoch = 0 THEN 'NOTHING' ELSE 'UNKNOWN' END,
                    CASE WHEN epoch > 0 THEN 'INELIGIBLE' END, CASE WHEN pending THEN now() END,
                    CASE WHEN pending THEN 'PENDING' END, CASE WHEN pending THEN now() + interval '1 hour' END
                FROM (VALUES (?, ?)) AS attempt(epoch, pending)
                """,
                workspace.getId(),
                postKey(asked),
                postKey(asked),
                asked.question(),
                asked.turn().getId(),
                developer,
                epoch,
                pendingCheck);
        try {
            assertThat(personData.preview(administrator, developer, List.of()).copies())
                    .containsExactly(
                            new ListedCopy(workspace.getId(), unconfirmedAnswers(asked, 1), CopyHandler.ADMINISTRATOR));
        } finally {
            jdbc.update("DELETE FROM agent_action WHERE idempotency_key=?", postKey(asked));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"FAILED", "CANCELLED"})
    void shouldListAnOlderAnswerThatEndedWithAnUnknownWrite(String state) {
        Asked earlier = ended(main, CHANNEL);
        post(earlier, Duration.ZERO);
        endPost(earlier, state, state.equals("FAILED") ? "REJECTED" : "WITHDRAWN", "UNKNOWN");

        assertThat(personData.preview(administrator, developer, List.of()).copies())
                .extracting(ListedCopy::locator)
                .containsExactly(unconfirmedAnswers(earlier, 1));
    }

    /** A refusal or withdrawal counts only if an earlier write could have reached Slack. */
    @Test
    void shouldListTheUnconfirmedAnswersOfEachDmInOneLine() {
        Asked first = ended(main, CHANNEL);
        Asked second = ended(main, CHANNEL);
        Asked elsewhere = ended(main, "D0EARLIER");
        for (Asked lost : List.of(first, second, elsewhere)) {
            post(lost, Duration.ZERO);
            endPost(lost, "UNCERTAIN", "WRITE_UNCONFIRMED");
        }
        Asked refused = ended(main, CHANNEL);
        post(refused, Duration.ZERO);
        endPost(refused, "FAILED", "REJECTED");
        Asked withdrawn = ended(main, CHANNEL);
        post(withdrawn, Duration.ZERO);
        endPost(withdrawn, "CANCELLED", "WITHDRAWN");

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

    /**
     * The author deleted two questions whose answers Slack never confirmed. One removal still runs, so the answer may be
     * in Slack. It is no send, so the erasure does not wait for it. Slack confirmed the other removal.
     */
    @Test
    void shouldListAnUnconfirmedAnswerThatIsTakenBackUntilSlackConfirmsThatItIsGone() {
        Asked removing = ended(main, CHANNEL);
        action(removing, developer, Duration.ZERO, "GONE");
        Asked gone = ended(main, CHANNEL);
        action(gone, developer, Duration.ZERO, "GONE");
        endPost(gone, "DONE", "COMPLETED");
        UUID request = previewId();
        assertThat(personData.get(request).copies())
                .containsExactly(
                        new ListedCopy(workspace.getId(), unconfirmedAnswers(removing, 1), CopyHandler.ADMINISTRATOR));

        personData.requestErasure(request, administrator, false, true);
        personData.run(request);

        assertComplete(request);
    }

    /** #5842: the wait for a send has an end. A day after it was enqueued, the answer is listed as unconfirmed. */
    @Test
    void shouldListAnAnswerThatHasBeenOnItsWayForADayInsteadOfWaiting() {
        Asked onItsWay = ended(main, CHANNEL);
        post(onItsWay, PersonDataReplyDeletions.LIMIT.plusMinutes(1));
        UUID request = previewId();
        assertThat(personData.get(request).copies())
                .containsExactly(
                        new ListedCopy(workspace.getId(), unconfirmedAnswers(onItsWay, 1), CopyHandler.ADMINISTRATOR));

        personData.requestErasure(request, administrator, false, true);
        personData.run(request);

        assertComplete(request);
    }

    /**
     * #5842: the reply went to a DM that nothing recorded, and the person moved to another DM since. Slack does not
     * find the message in the DM of now, which does not prove it gone.
     */
    @Test
    void shouldListAReplyWithoutARecordedDmThatSlackDoesNotFind() {
        slack.add(new SlackReplyDeletion.Outcome.NotDeletable("message_not_found"));
        Asked plain = answered(main, null);
        conversations.bindSlackIdentity(workspace.getId(), main.getId(), TEAM, "U0RELINKED", "D0RELINKED");
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        finishErasure(request);

        var stopped = personData.get(request);
        assertThat(stopped.request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.copies())
                .containsExactly(new ListedCopy(
                        workspace.getId(),
                        postedReply("D0RELINKED", plain) + SlackReplyDeletion.DM_UNRECORDED,
                        CopyHandler.DELETE_FAILED));
    }

    /**
     * #5842: the person moved to another DM between the admission and the first pass, so the request names one reply in
     * both DMs. An answer for the first DM says nothing about the second one, which the next pass asks for.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldAskInTheDmOfNowAfterSlackDidNotFindTheReplyInTheDmOfTheAdmission(boolean confirmed) {
        slack.add(new SlackReplyDeletion.Outcome.NotDeletable("message_not_found"));
        if (!confirmed) slack.add(new SlackReplyDeletion.Outcome.NotDeletable("message_not_found"));
        Asked plain = answered(main, null);
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        conversations.bindSlackIdentity(workspace.getId(), main.getId(), TEAM, "U0RELINKED", "D0RELINKED");
        finishErasure(request);

        String atAdmission = postedReply(CHANNEL, plain) + SlackReplyDeletion.DM_UNRECORDED;
        String now = postedReply("D0RELINKED", plain) + SlackReplyDeletion.DM_UNRECORDED;
        assertThat(deleted).containsExactly(atAdmission, now);
        if (confirmed) {
            assertComplete(request);
            return;
        }
        assertThat(personData.get(request).copies())
                .containsExactlyInAnyOrder(
                        new ListedCopy(workspace.getId(), atAdmission, CopyHandler.DELETE_FAILED),
                        new ListedCopy(workspace.getId(), now, CopyHandler.DELETE_FAILED));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepTheConfirmedDeleteAcrossPassesInEitherOrder(boolean deleteFirst) {
        Asked plain = answered(main, null);
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        if (!deleteFirst) slack.add(new SlackReplyDeletion.Outcome.NotDeletable("message_not_found"));
        personData.run(request);
        answerDeletes(request);
        replyDeletions.remove(request);
        assertThat(jdbc.queryForList(
                        "SELECT outcome FROM person_data_reply_deletion WHERE request_id=?", String.class, request))
                .containsExactly(deleteFirst ? "DELETED" : "NOT_CONFIRMED_GONE");

        // Only the request keeps the earlier outcome after retention removes the ended action.
        jdbc.update("DELETE FROM agent_action WHERE idempotency_key=? AND ended_at IS NOT NULL", postKey(plain));
        String now = postedReply("D0RELINKED", plain) + SlackReplyDeletion.DM_UNRECORDED;
        jdbc.update("""
                INSERT INTO person_data_reply_deletion(id, request_id, workspace_id, locator, created_at)
                VALUES (?, ?, ?, ?, now())
                """, UUID.randomUUID(), request, workspace.getId(), now);
        if (deleteFirst) slack.add(new SlackReplyDeletion.Outcome.NotDeletable("message_not_found"));
        replyDeletions.remove(request);
        answerDeletes(request);
        replyDeletions.remove(request);

        assertThat(deleted).containsExactly(postedReply(CHANNEL, plain) + SlackReplyDeletion.DM_UNRECORDED, now);
        assertThat(jdbc.queryForList(
                        "SELECT outcome FROM person_data_reply_deletion WHERE request_id=?", String.class, request))
                .containsExactly("DELETED", "DELETED");
        personData.run(request);
        assertComplete(request);
    }

    /** The request names one reply in two DMs. Slack deleted it by the first locator, so the second one needs no delete. */
    @Test
    void shouldAnswerBothLocatorsOfAReplyWithOneConfirmedDelete() {
        Asked plain = answered(main, null);
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        conversations.bindSlackIdentity(workspace.getId(), main.getId(), TEAM, "U0RELINKED", "D0RELINKED");
        finishErasure(request);

        assertComplete(request);
        assertThat(deleted).containsExactly(postedReply(CHANNEL, plain) + SlackReplyDeletion.DM_UNRECORDED);
    }

    /** #5842: a later step failed after the replies were settled. The next pass still finds a reply confirmed since. */
    @Test
    void shouldDeleteAnAnswerThatSlackConfirmsBetweenTwoPasses() {
        Asked late = ended(main, null);
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        settledReplies(request);
        sentTo(late, CHANNEL);
        Asked sent = confirmed(late);

        finishErasure(request);

        assertComplete(request);
        assertThat(deleted).containsExactly(postedReply(CHANNEL, sent));
    }

    /** #5842: a redaction drops the outbox row of an answer that Slack refused. That does not make it unconfirmed. */
    @Test
    void shouldNotListARefusedAnswerOnAPassAfterItsOutboxRowIsForgotten() {
        Asked refused = ended(main, CHANNEL);
        post(refused, Duration.ZERO);
        endPost(refused, "FAILED", "REJECTED");
        UUID request = previewId();
        personData.requestErasure(request, administrator, false, false);
        settledReplies(request);
        jdbc.update("DELETE FROM agent_action WHERE idempotency_key=?", postKey(refused));

        personData.run(request);

        assertComplete(request);
    }

    /** #5842: an answer whose send starts after the admission would stay in Slack, so it is not sent. */
    @Test
    void shouldSendNoNewAnswerToAPersonWhoseErasureIsAdmitted() {
        Asked waiting = ended(main, null);
        assertThat(admitsReply(waiting)).isTrue();
        UUID request = previewId();

        personData.requestErasure(request, administrator, false, false);

        assertThat(admitsReply(waiting)).isFalse();
    }

    private boolean admitsReply(Asked asked) {
        return Boolean.TRUE.equals(transactions.execute(tx -> slackMessages.admitReply(
                workspace.getId(), asked.question(), asked.turn().getId(), TEAM, CHANNEL, () -> {})));
    }

    /**
     * #5449: Slack did not confirm the post. The person erasure lists the reply, and a workspace purge no longer waits for
     * the receipt that already settled the copy.
     */
    @Test
    void shouldPurgeTheWorkspaceOfAnUnconfirmedSlackReplyThatTheErasureLists() {
        Asked asked = ask(main, ConversationTurn.Surface.SLACK);
        UUID feedback = claimed(asked.turn());
        end(asked.turn(), ConversationTurn.Status.DONE, showing(feedback));
        completion.recordUncertain(workspace.getId(), asked.turn().getId());
        assertThat(settled(feedback)).isEqualTo("UNCONFIRMED/WRITE_STARTED/-");
        assertThat(lastError(feedback)).isEqualTo("Slack did not confirm what Hephaestus's answer showed.");

        assertThat(personData.preview(administrator, developer, List.of()).externalDeliveries())
                .extracting(ExternalDelivery::locator)
                .containsExactly("slack:" + TEAM + "/" + CHANNEL + "?after=" + asked.slackTs() + "&question="
                        + asked.question());
        transactions.executeWithoutResult(tx -> practicesPurge.deleteWorkspaceData(workspace.getId()));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM feedback WHERE id=?", Long.class, feedback))
                .isZero();
        assertThat(copies(feedback)).isZero();
    }

    /**
     * #5449: a history removal takes back the running attempt that claimed the feedback. The receipt it makes due settles
     * every claim written before the removal, by the database clock that wrote the claim. The server's clock here trails
     * the database's by a minute; a window that ends at the server's time would leave the claim unsettled for good.
     */
    @Test
    void shouldSettleTheClaimOfAnAttemptThatAHistoryRemovalTookBackWhenTheServerClockTrails() {
        Asked asked = ask(main, ConversationTurn.Surface.APP);
        UUID feedback = claimed(asked.turn());
        var trailing = new ConversationHistoryRemoval(
                conversationRows,
                scopeFence,
                entryRows,
                turnRows,
                turnRuns,
                events,
                Clock.offset(Clock.systemUTC(), Duration.ofMinutes(-1)));

        Boolean fenced = transactions.execute(tx -> {
            owners.ofJob(developer);
            return trailing.fence(workspace.getId(), developer, List.of(asked.question()));
        });

        assertThat(fenced).isTrue();
        assertThat(settled(feedback)).isEqualTo("UNCONFIRMED/WRITE_STARTED/-");
        assertThat(lastError(feedback))
                .as("the receipt of the taken-back attempt")
                .isEqualTo("Hephaestus's answer was lost while it showed the feedback.");
    }

    /**
     * A claim without a receipt may still be on its way to Slack. The preview lists it for the administrator, and the
     * erasure is admitted and waits for it with its hold.
     */
    @Test
    void shouldWaitForAClaimThatNoReceiptSettled() {
        Asked asked = ask(main, ConversationTurn.Surface.SLACK);
        UUID feedback = claimed(asked.turn());

        var preview = personData.preview(administrator, developer, List.of());
        assertThat(preview.copies()).anySatisfy(copy -> {
            assertThat(copy.handler()).isEqualTo(CopyHandler.ADMINISTRATOR);
            assertThat(copy.locator()).contains("of feedback " + feedback).contains("an answer without a receipt");
        });
        UUID request = preview.request().getId();
        personData.requestErasure(request, administrator, false, false);

        var stopped = personData.get(request).request();
        assertThat(stopped.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.getFailureCode()).isEqualTo("EXTERNAL_COPIES_REQUIRE_REMOVAL");
        assertThat(jdbc.queryForObject("SELECT status FROM account WHERE id=?", String.class, developer))
                .as("the erasure is admitted")
                .isEqualTo("DELETING");
    }

    /** A Slack answer that showed the developer's feedback and that Slack confirmed, sent to the recorded DM. */
    private Asked delivered(Conversation conversation) {
        Asked asked = deliveredTo(conversation, CHANNEL, developer);
        UUID feedback = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT feedback_id FROM feedback_copy WHERE conversation_turn_id=?",
                UUID.class,
                asked.turn().getId()));
        assertThat(settled(feedback)).startsWith("DELIVERED/");
        return asked;
    }

    /**
     * A Slack answer in {@code channel} that showed feedback about each of {@code people}, and that Slack confirmed. With
     * no channel, the send recorded none: a reply from before the recorded DM.
     */
    private Asked deliveredTo(Conversation conversation, @Nullable String channel, long... people) {
        Asked asked = ask(conversation, ConversationTurn.Surface.SLACK);
        var feedback = new ArrayList<UUID>();
        for (long person : people)
            feedback.add(ConversationFeedbackRows.claimedBy(
                    jdbc, workspace.getId(), person, asked.turn().getId(), WORDS));
        if (channel != null) sentTo(asked, channel);
        end(asked.turn(), ConversationTurn.Status.DONE, showingAll(feedback));
        String replyTs = nextSlackTs();
        slackMessages.link(workspace.getId(), answers(asked.turn()).getFirst(), replyTs);
        completion.recordDelivery(workspace.getId(), asked.turn().getId(), Set.copyOf(feedback), Set.of());
        // A receipt delivers the copy of the conversation's own person; another person's copy in the same answer
        // settles unconfirmed. Both name the reply by its ts, so the erasure deletes it either way.
        for (UUID shown : feedback) assertThat(settled(shown)).matches("(DELIVERED|UNCONFIRMED)/.*");
        return new Asked(asked.turn(), asked.question(), asked.slackTs(), replyTs);
    }

    /** A Slack answer without feedback that Slack confirmed. With no channel, the send recorded none. */
    private Asked answered(Conversation conversation, @Nullable String channel) {
        Asked asked = ended(conversation, channel);
        return confirmed(asked);
    }

    /** A Slack answer without feedback whose post Slack has not confirmed yet. */
    private Asked ended(Conversation conversation, @Nullable String channel) {
        Asked asked = ask(conversation, ConversationTurn.Surface.SLACK);
        if (channel != null) sentTo(asked, channel);
        end(asked.turn(), ConversationTurn.Status.DONE, List.of(answer("The image is pinned.")));
        return asked;
    }

    private Asked confirmed(Asked asked) {
        String replyTs = nextSlackTs();
        slackMessages.link(workspace.getId(), answers(asked.turn()).getFirst(), replyTs);
        return new Asked(asked.turn(), asked.question(), asked.slackTs(), replyTs);
    }

    /** The outbox row of an answer whose send Slack has not answered yet, enqueued {@code age} ago. */
    private void post(Asked asked, Duration age) {
        post(asked, developer, age);
    }

    private void post(Asked asked, long account, Duration age) {
        action(asked, account, age, "PRESENT");
    }

    private void action(Asked asked, long account, Duration age, String wanted) {
        action(asked, account, age, wanted, null);
    }

    private void action(Asked asked, long account, Duration age, String wanted, @Nullable String retryBlock) {
        jdbc.update(
                """
                INSERT INTO agent_action(id,workspace_id,kind,lane_key,idempotency_key,delivery_key,state,payload,
                    subject_account_id,attempts,max_attempts,lease_epoch,leased_until,write_started_at,next_attempt_at,
                    created_at,updated_at, wanted, seen, slack_retry_block)
                VALUES (uuidv7(),?,'SLACK_POST',?,?,'v0:'||gen_random_uuid(),'EXECUTING',
                    jsonb_build_object('entryId',?::text),?,1,8,1,now()+interval '1 hour',now(),now(),
                    now()-make_interval(secs=>?),now(), ?, 'UNKNOWN', ?)
                """,
                workspace.getId(),
                postKey(asked),
                postKey(asked),
                asked.question().toString(),
                account,
                age.toSeconds(),
                wanted,
                retryBlock);
    }

    /** Ends the send of {@link #post} with Slack's answer. */
    private void endPost(Asked asked, String state, String reason) {
        endPost(asked, state, reason, state.equals("UNCERTAIN") ? "UNKNOWN" : "NOTHING");
    }

    private void endPost(Asked asked, String state, String reason, String seen) {
        assertThat(jdbc.update(
                        "UPDATE agent_action SET state=?,seen = CASE ? WHEN 'DONE' THEN wanted ELSE ? END,"
                                + "stop_reason=?,payload=NULL,leased_until=NULL,ended_at=now()"
                                + " WHERE idempotency_key=? AND state='EXECUTING'",
                        state,
                        state,
                        seen,
                        reason,
                        postKey(asked)))
                .isOne();
    }

    private static String postKey(Asked asked) {
        return ConversationSlackReplies.replyKey(asked.question());
    }

    /** The line for the unconfirmed answers in {@link #CHANNEL}, from the first of their questions. */
    private static String unconfirmedAnswers(Asked first, int count) {
        return "slack:" + TEAM + "/" + CHANNEL + "?after=" + first.slackTs() + "&answers=" + count;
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

    /** A Slack answer that showed the developer's feedback and that Slack did not confirm: a reply with no ts to delete. */
    private Asked unconfirmed(Conversation conversation) {
        Asked asked = ask(conversation, ConversationTurn.Surface.SLACK);
        UUID feedback = claimed(asked.turn());
        sentTo(asked, CHANNEL);
        end(asked.turn(), ConversationTurn.Status.DONE, showing(feedback));
        completion.recordUncertain(workspace.getId(), asked.turn().getId());
        return asked;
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

    /** The DM that the post adapter records on the question in the transaction that admits the send. */
    private void sentTo(Asked asked, String channel) {
        transactions.executeWithoutResult(
                tx -> slackMessages.recordDestination(workspace.getId(), asked.question(), TEAM, channel));
    }

    private static String postedReply(String channel, Asked asked) {
        return "slack:" + TEAM + "/" + channel + "/" + asked.replyTs() + "?question=" + asked.question();
    }

    private record Asked(
            ConversationTurn turn,
            UUID question,
            @Nullable String slackTs,
            @Nullable String replyTs) {
        Asked(ConversationTurn turn, UUID question, @Nullable String slackTs) {
            this(turn, question, slackTs, null);
        }
    }

    /** A claimed and admitted attempt of a new question in the conversation. */
    private Asked ask(Conversation conversation, ConversationTurn.Surface surface) {
        String ts = surface == ConversationTurn.Surface.SLACK ? nextSlackTs() : null;
        var submitted = turns.submit(
                workspace.getId(),
                conversation.getId(),
                new ConversationTurnService.Question(
                        surface, "What did the review say?", UUID.randomUUID().toString(), ts, null));
        ConversationTurn turn = claims.claim(submitted.turn());
        admit(turn);
        return new Asked(turn, submitted.question().getId(), ts);
    }

    private void admit(ConversationTurn turn) {
        transactions.executeWithoutResult(tx -> turns.admit(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                ConversationTurnStarter.admission(ADMITTED).toJson()));
    }

    /** The developer's feedback that the attempt claimed through {@code show_feedback}. */
    private UUID claimed(ConversationTurn turn) {
        return ConversationFeedbackRows.claimedBy(jdbc, workspace.getId(), developer, turn.getId(), WORDS);
    }

    private static List<JsonNode> showing(UUID feedback) {
        return List.of(
                ConversationLedgerFixtures.showFeedback(
                        ConversationLedgerFixtures.piId(), "Here is what I saw.", Map.of("call-1", feedback), WORDS),
                ConversationLedgerFixtures.toolResult(
                        ConversationLedgerFixtures.piId(), "call-1", "show_feedback", "Shown", false));
    }

    private static List<JsonNode> showingAll(List<UUID> feedback) {
        var calls = new LinkedHashMap<String, UUID>();
        for (int call = 0; call < feedback.size(); call++) calls.put("call-" + (call + 1), feedback.get(call));
        var entries = new ArrayList<JsonNode>();
        entries.add(ConversationLedgerFixtures.showFeedback(
                ConversationLedgerFixtures.piId(), "Here is what I saw.", calls, WORDS));
        calls.keySet()
                .forEach(call -> entries.add(ConversationLedgerFixtures.toolResult(
                        ConversationLedgerFixtures.piId(), call, "show_feedback", "Shown", false)));
        return entries;
    }

    /** A second person in the workspace with a Slack DM of their own, by account. */
    private long teammate(String dm) {
        User mate = persistUser("copy-mate-" + UUID.randomUUID().toString().substring(0, 8));
        ensureMembership(workspace, mate, Membership.WorkspaceRole.MEMBER);
        long account = accountId(mate);
        Conversation theirs = conversations.findOrCreateMain(workspace.getId(), account);
        conversations.bindSlackIdentity(workspace.getId(), theirs.getId(), TEAM, "U" + dm, dm);
        return account;
    }

    /** Runs the request's first delete that may still run, once, with Slack's next answer. */
    private void answerOnce(UUID request) {
        answerLane(openLanes(request).getFirst());
    }

    private static JsonNode answer(String text) {
        return ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), text);
    }

    private void end(ConversationTurn turn, ConversationTurn.Status outcome, List<JsonNode> entries) {
        completion.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnCompletion.Ending(
                        outcome, entries, outcome == ConversationTurn.Status.FAILED ? "x" : null, null, null, null));
    }

    private String settled(UUID feedback) {
        ConversationReceipts.awaitSettled(jdbc);
        return ConversationFeedbackRows.settled(jdbc, feedback);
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

    private long copies(UUID feedback) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM feedback_copy WHERE feedback_id=?", Long.class, feedback));
    }

    /** Why the receipt left the feedback's conversation copy unconfirmed; {@code null} while no receipt settled it. */
    private @Nullable String lastError(UUID feedback) {
        return jdbc.queryForObject(
                "SELECT chat_last_error FROM feedback_copy WHERE feedback_id=? AND kind='CHAT_TURN'",
                String.class,
                feedback);
    }

    private long unredactedAnswers(ConversationTurn turn) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM conversation_entry WHERE turn_id=? AND kind='ANSWER' AND redacted_at IS NULL",
                Long.class,
                turn.getId()));
    }

    private List<UUID> answers(ConversationTurn turn) {
        return jdbc
                .queryForList(
                        "SELECT id FROM conversation_entry WHERE turn_id=? AND kind='ANSWER' ORDER BY seq",
                        UUID.class,
                        turn.getId())
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private static String nextSlackTs() {
        return "1700000000." + String.format("%06d", SLACK_TS.incrementAndGet());
    }
}
