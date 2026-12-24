package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.PracticePageFeedbackRouter;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.PracticePageFeedbackService;
import de.tum.cit.aet.hephaestus.mentor.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckFacts;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ReviewHistoryStartRows;
import de.tum.cit.aet.hephaestus.testconfig.SpiedClock;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.MissingNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Each live copy on the person's work has one set of controls on their practice page, and the copy decides which cards
 * have them. A replaced card keeps the copy that no newer card reads, with the commands that take it off the work and
 * put it back. The page keeps a replaced card with its words for its answer, and otherwise shows only its copy while
 * the copy offers the person a command. No card leaves the page while its copy offers one.
 */
class CardOfReplacedFeedbackIntegrationTest extends AbstractCardCommandIntegrationTest {

    @Autowired
    PracticePageFeedbackService practicePage;

    @Autowired
    SqlStatementCounter statements;

    @Autowired
    FeedbackSupersession supersession;

    // The mocks of FeedbackPreparationReceiptIntegrationTest, so that both share one reviewed context.
    @MockitoBean
    CurrentDeveloperLookup currentDeveloper;

    @MockitoBean
    RegisteredItemLabels itemLabels;

    @MockitoBean
    ResultVisibilityPolicy resultVisibility;

    @MockitoBean
    PracticePageFeedbackRouter pageRouter;

    @TestBean(methodName = SpiedClock.SYSTEM_TIME)
    Clock clock;

    @MockitoSpyBean
    HistoryCustodyQuery historyCustody;

    /** Evidence authorization has its own tests; here the page shows each card whose evidence it reads. */
    @BeforeEach
    void readAsThePerson() {
        asThePerson();
        when(resultVisibility.asOneRead(anyLong(), any()))
                .thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
        when(resultVisibility.permitsShown(anyLong(), anyCollection(), any(SourceUsePurpose.class)))
                .thenAnswer(call -> call.<Collection<ResultFacts>>getArgument(1).stream()
                        .map(ResultFacts::id)
                        .collect(Collectors.toSet()));
    }

    /**
     * The person answered the card. The page keeps it for that answer with its words, so it stays after its copy offers
     * no command any more, as a card without a command.
     */
    @Test
    void shouldWithdrawAndRestoreTheCopyOnTheFirstWorkFromTheAnsweredReplacedCard() {
        provider.retraction = CopyUpdateKind.EDITED;
        var first = posted();
        withEvidence(first);
        var replacement = replaceAnswered(first, otherWork());

        var replaced = onThePage(first);
        assertThat(replaced.path("kind").asString()).isEqualTo("REPLACED");
        assertThat(replaced.path("headline").asString()).isNotEmpty();
        assertThat(replaced.path("copy").path("state").asString()).isEqualTo("POSTED");
        // The replacement reads the copy of its own work only, so each copy has one card.
        assertThat(card(replacement).path("copyState").asString()).isEqualTo("NONE");
        withdrawAndRestore(first);
        withdrawFromThePage(first);

        var restore = restoreAfterTheWorkMerged(first);

        assertThat(command(first, restore).path("reason").asString()).isEqualTo("work-moved-on");
        var card = onThePage(first);
        assertThat(card.path("kind").asString()).isEqualTo("REPLACED");
        assertThat(card.path("copy").path("state").asString()).isEqualTo("WITHDRAWN");
        assertThat(allowed(card(first))).isEmpty();
    }

    /** The start limits what a review reads, not which card it replaces or which copy the person takes off the work. */
    @Test
    void shouldReplaceTheCardAndWithdrawTheCopyOfAReviewFromBeforeTheHistoryStart() {
        provider.retraction = CopyUpdateKind.EDITED;
        var first = posted();
        withEvidence(first);
        ReviewHistoryStartRows.set(jdbc, Instant.now());

        var replacement = replaceAnswered(first, otherWork());

        assertThat(feedback.findById(replacement).orElseThrow().getReplacesId()).isEqualTo(first);
        assertThat(onThePage(first).path("kind").asString()).isEqualTo("REPLACED");
        withdrawAndRestore(first);
        withdrawFromThePage(first);
        assertThat(onThePage(first).path("copy").path("state").asString()).isEqualTo("WITHDRAWN");
    }

    /** A replaced card takes the copy off the work and puts it back; it never posts words that never reached it. */
    @Test
    void shouldOfferNoPostFromTheReplacedCardOfACopyThatMissedItsDeadline() {
        var first = missed();
        replaceAnswered(first, otherWork());

        var card = card(first);

        assertThat(card.path("copyState").asString()).isEqualTo("DEADLINE_PASSED");
        assertThat(allowed(card)).isEmpty();
    }

    /**
     * The replacement reviewed the same work and posted a copy of its own. The first copy stays on the work, and no card
     * of the replacement reads it, so the replaced card keeps it.
     */
    @Test
    void shouldKeepTheCopyOnTheAnsweredReplacedCardWhenTheReplacementPostedItsOwnCopyOnTheSameWork() {
        var first = posted();
        withEvidence(first);
        var replacement = postedOnAnotherReview();
        replaceAnswered(first, replacement);

        var replaced = onThePage(first);

        assertThat(replaced.path("kind").asString()).isEqualTo("REPLACED");
        assertThat(replaced.path("copy").path("state").asString()).isEqualTo("POSTED");
        assertThat(allowed(card(first))).containsExactly("WITHDRAW");
        assertThat(card(replacement).path("copyState").asString()).isEqualTo("POSTED");
        assertThat(allowed(card(replacement))).containsExactly("WITHDRAW");
    }

    @Test
    void shouldKeepTheReplacedCardFromAnotherPerson() {
        var first = posted();
        replaceAnswered(first, otherWork());
        long other = anotherMember("Other developer");
        var othersFirst = page(other, reviewId, AT);
        replaceAnswered(othersFirst, page(other, review(otherItem()), Instant.now()));
        long writes = writes();

        assertThat(onThePage(othersFirst).isMissingNode()).isTrue();
        var unknown = notFound(card(path(UUID.randomUUID())));
        assertThat(notFound(card(path(othersFirst)))).isEqualTo(unknown);
        assertThat(notFound(withdraw(path(othersFirst)))).isEqualTo(unknown);
        assertThat(writes()).isEqualTo(writes);
    }

    /**
     * Another member of the workspace, signed in as themselves, reads and commands the person's replaced card. The current
     * developer is that member for each of their requests, so a command path that took the person from anywhere else
     * would act on the card.
     */
    @Test
    void shouldGiveAnotherMemberNeitherTheReplacedCardNorItsCommands() {
        provider.retraction = CopyUpdateKind.EDITED;
        var first = posted();
        withEvidence(first);
        replaceUnanswered(first, otherWork());
        long member = anotherMember("Second member");
        var revision = card(first).path("revision").asString();

        asTheMember(member);
        var unknown = notFound(asMember(member, client.get().uri(path(UUID.randomUUID()) + "/card")));
        long writes = writes();
        assertThat(notFound(asMember(member, client.get().uri(path(first) + "/card"))))
                .isEqualTo(unknown);
        assertThat(notFound(asMember(member, command(first, revision, "WITHDRAW"))))
                .isEqualTo(unknown);
        assertThat(onTheMembersPage(member, first).isMissingNode()).isTrue();
        assertThat(writes()).isEqualTo(writes);
        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED));

        asThePerson();
        withdrawFromThePage(first);
        revision = card(first).path("revision").asString();

        asTheMember(member);
        writes = writes();
        assertThat(notFound(asMember(member, command(first, revision, "POST_EXACT"))))
                .isEqualTo(unknown);
        assertThat(onTheMembersPage(member, first).isMissingNode()).isTrue();
        assertThat(writes()).isEqualTo(writes);
        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.RETRACTED));
        assertThat(decisions.findByWorkspaceIdAndFeedbackIdOrderByDecidedAtDescIdDesc(workspace.getId(), feedbackId))
                .noneMatch(decision -> Objects.equals(decision.getActorAccountId(), member));
    }

    @Test
    void shouldKeepTheReplacedCardFromAnotherWorkspace() {
        var first = posted();
        replaceAnswered(first, otherWork());
        var otherWorkspace = createWorkspace(
                "replaced-card-other",
                "Replaced card other",
                "replaced-card-other-org",
                AccountType.ORG,
                persistUser("replaced-card-other-owner"));
        ensureAdminMembership(otherWorkspace);
        String elsewhere = "/workspaces/" + otherWorkspace.getWorkspaceSlug() + "/practices/feedback/";
        long writes = writes();

        var unknown = notFound(card(elsewhere + UUID.randomUUID()));
        assertThat(notFound(card(elsewhere + first))).isEqualTo(unknown);
        assertThat(notFound(withdraw(elsewhere + first))).isEqualTo(unknown);
        assertThat(writes()).isEqualTo(writes);
    }

    /**
     * Nobody answered the card, so the page shows only its copy, and only while the copy offers a command. The person
     * withdraws and restores the copy from that card.
     */
    @Test
    void shouldKeepTheUnansweredReplacedCardOnThePageWhileItsCopyOffersACommand() {
        provider.retraction = CopyUpdateKind.EDITED;
        var first = posted();
        withEvidence(first);
        replaceUnanswered(first, otherWork());
        assertThat(onThePage(first).path("kind").asString()).isEqualTo("COPY_ONLY");
        withdrawAndRestore(first);
        withdrawFromThePage(first);

        var restore = restoreAfterTheWorkMerged(first);

        // The page shows why the restore was refused for as long as it shows a closed card.
        var refusedCard = onThePage(first);
        assertThat(refusedCard.path("kind").asString()).isEqualTo("COPY_ONLY");
        assertThat(refusedCard.path("copy").path("state").asString()).isEqualTo("WITHDRAWN");
        assertThat(allowed(card(first))).isEmpty();
        var refused = command(first, restore);
        assertThat(refused.path("state").asString()).isEqualTo("REFUSED");
        assertThat(refused.path("reason").asString()).isEqualTo("work-moved-on");

        pastTheClosedCardTime();

        assertThat(onThePage(first).isMissingNode()).isTrue();
        var unknown = notFound(card(path(UUID.randomUUID())));
        assertThat(notFound(card(path(first)))).isEqualTo(unknown);
        assertThat(notFound(commandOf(first, restore))).isEqualTo(unknown);
    }

    @Test
    void shouldLeaveTheUnansweredReplacedCardOffThePageWithoutACopyOnTheFirstWork() {
        var first = page();
        withEvidence(first);
        assertThat(onThePage(first).isMissingNode()).isFalse();
        replaceUnanswered(first, otherWork());

        assertThat(onThePage(first).isMissingNode()).isTrue();
        assertThat(notFound(card(path(first)))).isEqualTo(notFound(card(path(UUID.randomUUID()))));
    }

    /** The copy never reached the work, and a replaced card posts nothing, so the copy offers no command. */
    @Test
    void shouldLeaveTheUnansweredReplacedCardOffThePageWhenItsCopyCanNoLongerBePosted() {
        var first = missed();
        withEvidence(first);
        assertThat(onThePage(first).isMissingNode()).isFalse();
        replaceUnanswered(first, otherWork());

        assertThat(onThePage(first).isMissingNode()).isTrue();
        assertThat(notFound(withdraw(path(first)))).isEqualTo(notFound(card(path(UUID.randomUUID()))));
    }

    /**
     * The replacement reviewed the same work and posted a copy of its own. Nobody answered the first card, but its copy
     * is still on the work, so the page shows the copy.
     */
    @Test
    void shouldShowOnlyTheCopyOfTheUnansweredReplacedCardWhenTheReplacementPostedItsOwnCopyOnTheSameWork() {
        var first = posted();
        withEvidence(first);
        var replacement = postedOnAnotherReview();
        replaceUnanswered(first, replacement);

        var replaced = onThePage(first);

        assertThat(replaced.path("kind").asString()).isEqualTo("COPY_ONLY");
        assertThat(replaced.path("copy").path("state").asString()).isEqualTo("POSTED");
        assertThat(allowed(card(first))).containsExactly("WITHDRAW");
        assertThat(allowed(card(replacement))).containsExactly("WITHDRAW");
    }

    /** The replacement reviewed the same work but has no copy on it, so the first copy keeps its card. */
    @Test
    void shouldShowOnlyTheCopyOfTheUnansweredReplacedCardWhenTheReplacementHasNoCopy() {
        var first = posted();
        withEvidence(first);
        var replacement = page(developerId, review(itemId), Instant.now());
        replaceUnanswered(first, replacement);

        var replaced = onThePage(first);

        assertThat(replaced.path("kind").asString()).isEqualTo("COPY_ONLY");
        assertThat(replaced.path("copy").path("state").asString()).isEqualTo("POSTED");
        assertThat(allowed(card(first))).containsExactly("WITHDRAW");
        assertThat(card(replacement).path("copyState").asString()).isEqualTo("NONE");
    }

    /**
     * Feedback A on the work, B on other work, then C on the first work again, each replacing the one before. C's copy is
     * the edit of A's copy, so both walk to one copy. The copy has one card, the newest: C.
     */
    @Test
    void shouldGiveTheCopyOfAChainOfReplacementsOneCard() {
        var first = posted();
        withEvidence(first);
        var between = otherWork();
        replaceUnanswered(first, between);
        UUID again = review(itemId);
        jdbc.update(
                "UPDATE feedback SET state = 'REPLACED' WHERE workspace_id = ? AND id = ?",
                workspace.getId(),
                feedbackId);
        var edit = feedback.saveAndFlush(Feedback.builder()
                .id(FeedbackIds.onWork(workspace.getId(), again, developerId))
                .workspaceId(workspace.getId())
                .reviewId(again)
                .itemId(itemId)
                .developerId(developerId)
                .destination(FeedbackDestination.ON_WORK)
                .state(FeedbackState.DELIVERED)
                .body("Name the failure case.")
                .replacesId(feedbackId)
                .composition(mapper.createObjectNode().put("editOf", feedbackId.toString()))
                .createdAt(Instant.now())
                .deliveredAt(Instant.now())
                .build());
        summary(edit, FeedbackCopyState.POSTED);
        var newest = page(developerId, again, Instant.now());
        withEvidence(newest);
        replaceUnanswered(between, newest);
        long writes = writes();

        assertThat(card(newest).path("copyState").asString()).isEqualTo("POSTED");
        assertThat(allowed(card(newest))).containsExactly("WITHDRAW");
        assertThat(onThePage(newest).path("kind").asString()).isEqualTo("FEEDBACK");
        assertThat(onThePage(newest).path("copy").path("state").asString()).isEqualTo("POSTED");
        assertThat(onThePage(first).isMissingNode()).isTrue();
        assertThat(onThePage(between).isMissingNode()).isTrue();
        var unknown = notFound(card(path(UUID.randomUUID())));
        assertThat(notFound(card(path(first)))).isEqualTo(unknown);
        assertThat(notFound(withdraw(path(first)))).isEqualTo(unknown);
        assertThat(notFound(card(path(between)))).isEqualTo(unknown);
        assertThat(writes()).isEqualTo(writes);
    }

    /**
     * The first review of the work posted a copy, with a card for one practice. A later review of the same work has a card
     * for another practice and edited that copy in place. Both cards are current, and both walk to the edit. The copy has
     * one set of controls, on the later card. The first card says "A later review of this work updated the copy", and
     * takes no command.
     */
    @Test
    void shouldGiveTheCopyThatALaterReviewEditedOneSetOfControls() {
        var edited = editedByALaterReview();
        long writes = writes();

        var earlier = card(edited.first());
        assertThat(earlier.path("copyState").asString()).isEqualTo("UPDATED_LATER");
        assertThat(allowed(earlier)).isEmpty();
        assertThat(onThePage(edited.first()).path("copy").path("state").asString())
                .isEqualTo("UPDATED_LATER");
        assertThat(rejected(send(
                        edited.first(),
                        UUID.randomUUID(),
                        earlier.path("revision").asString(),
                        "WITHDRAW")))
                .isEqualTo("card-command.rejected.not-allowed-now");
        assertThat(writes()).isEqualTo(writes);

        var owner = card(edited.newest());
        assertThat(owner.path("copyState").asString()).isEqualTo("POSTED");
        assertThat(allowed(owner)).containsExactly("WITHDRAW");
        assertThat(onThePage(edited.newest()).path("copy").path("state").asString())
                .isEqualTo("POSTED");
        accepted(send(edited.newest(), UUID.randomUUID(), owner.path("revision").asString(), "WITHDRAW"));
        assertThat(jdbc.queryForList(
                        "SELECT feedback_id FROM feedback_decision WHERE workspace_id = ? AND action = 'WITHDRAW'",
                        UUID.class,
                        workspace.getId()))
                .containsExactly(edited.edit());
        // The owner's connection: the app role reads a command only in the owner scope of its workspace.
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList(
                                "SELECT feedback_id FROM card_command WHERE workspace_id = ?",
                                UUID.class,
                                workspace.getId()))
                .containsExactly(edited.newest());
    }

    /**
     * The later card's withdrawal runs on the copy. Only the later card shows the open command, and only it serves the
     * command by its operation ID.
     */
    @Test
    void shouldShowTheOpenCommandOnTheCopyOnlyOnTheLaterCard() {
        var edited = editedByALaterReview();
        UUID operationId = UUID.randomUUID();

        accepted(send(
                edited.newest(),
                operationId,
                card(edited.newest()).path("revision").asString(),
                "WITHDRAW"));

        assertThat(card(edited.newest())
                        .path("pendingCommand")
                        .path("operationId")
                        .asString())
                .isEqualTo(operationId.toString());
        var earlier = card(edited.first());
        assertThat(earlier.path("copyState").asString()).isEqualTo("UPDATED_LATER");
        assertThat(earlier.has("pendingCommand")).isFalse();
        assertThat(notFound(commandOf(edited.first(), operationId))).isEqualTo(notFound(card(path(UUID.randomUUID()))));
        assertThat(command(edited.newest(), operationId).path("state").asString())
                .isEqualTo("PENDING");
    }

    /**
     * An admin withdrew the later card, and a withdrawn card shows no copy controls. The earlier card keeps the copy and
     * its Withdraw.
     */
    @Test
    void shouldKeepTheControlsOnTheEarlierCardWhenTheLaterCardIsWithdrawn() {
        var edited = editedByALaterReview();
        jdbc.update(
                "INSERT INTO feedback_decision(id,workspace_id,feedback_id,action,actor_account_id,note)"
                        + " VALUES (?,?,?,'WITHDRAW',?,'Withdraw the wrong feedback')",
                UUID.randomUUID(),
                workspace.getId(),
                edited.newest(),
                anotherMember("Workspace admin"));
        asThePerson();

        var earlier = card(edited.first());

        assertThat(earlier.path("copyState").asString()).isEqualTo("POSTED");
        assertThat(allowed(earlier)).containsExactly("WITHDRAW");
        assertThat(onThePage(edited.first()).path("copy").path("state").asString())
                .isEqualTo("POSTED");
        accepted(
                send(edited.first(), UUID.randomUUID(), earlier.path("revision").asString(), "WITHDRAW"));
        // The owner's connection: the app role reads a command only in the owner scope of its workspace.
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList(
                                "SELECT copy_feedback_id FROM card_command WHERE workspace_id = ? AND feedback_id = ?",
                                UUID.class,
                                workspace.getId(),
                                edited.first()))
                .containsExactly(edited.edit());
    }

    /** The cards of the first and the later review, and the edit of the first review's copy that both reach. */
    private record Edited(UUID first, UUID newest, UUID edit) {}

    /**
     * The first review's card and posted copy, and a later review of the same work that edited the copy in place and has
     * a card of its own.
     */
    private Edited editedByALaterReview() {
        var first = posted();
        withEvidence(first);
        UUID later = review(itemId);
        jdbc.update(
                "UPDATE feedback SET state = 'REPLACED' WHERE workspace_id = ? AND id = ?",
                workspace.getId(),
                feedbackId);
        var edit = feedback.saveAndFlush(Feedback.builder()
                .id(FeedbackIds.onWork(workspace.getId(), later, developerId))
                .workspaceId(workspace.getId())
                .reviewId(later)
                .itemId(itemId)
                .developerId(developerId)
                .destination(FeedbackDestination.ON_WORK)
                .state(FeedbackState.DELIVERED)
                .body("Name the failure case.")
                .replacesId(feedbackId)
                .composition(mapper.createObjectNode().put("editOf", feedbackId.toString()))
                .createdAt(Instant.now())
                .deliveredAt(Instant.now())
                .build());
        summary(edit, FeedbackCopyState.POSTED);
        var newest = page(developerId, later, Instant.now());
        withEvidence(newest);
        return new Edited(first, newest, edit.getId());
    }

    /**
     * Nobody read the replaced feedback, so its words never passed delivery. The card shows only the work and its copy,
     * is not new, and showing it records no first read.
     */
    @Test
    void shouldShowOnlyTheWorkAndTheCopyOnTheCardOfUnreadReplacedFeedback() {
        var unread = unreadWithAPostedCopy();
        replaceUnanswered(unread, otherWork());

        var card = onThePage(unread);

        assertThat(card.propertyNames()).containsExactlyInAnyOrder("kind", "id", "item", "preparedAt", "copy");
        assertThat(card.path("kind").asString()).isEqualTo("COPY_ONLY");
        assertThat(card.path("item").path("id").asString()).isEqualTo(String.valueOf(itemId));
        assertThat(card.path("copy").path("state").asString()).isEqualTo("POSTED");
        assertThat(allowed(card(unread))).containsExactly("WITHDRAW");
        assertNoWords(card(unread));
        var row = feedback.findById(unread).orElseThrow();
        assertThat(row.getState()).isEqualTo(FeedbackState.REPLACED);
        assertThat(row.getDeliveredAt()).isNull();
    }

    /** The person closed the card long ago, but its copy is still on the work, so the card stays with its command. */
    @Test
    void shouldKeepAClosedCardPastItsTimeWhileItsCopyOffersACommand() {
        var first = posted();
        withEvidence(first);
        answeredLongAgo(first);

        var card = onThePage(first);

        assertThat(card.path("kind").asString()).isEqualTo("FEEDBACK");
        assertThat(card.path("closedAt").asString()).isNotEmpty();
        assertThat(card.path("copy").path("state").asString()).isEqualTo("POSTED");
        assertThat(allowed(card(first))).containsExactly("WITHDRAW");
    }

    /** The practice no longer shows the page unasked, so the card keeps only its copy, which the person can withdraw. */
    @Test
    void shouldShowOnlyTheCopyWhenThePracticeNoLongerShowsTheCard() {
        var first = posted();
        withEvidence(first);
        narrowTheMode();

        var card = onThePage(first);

        assertThat(card.path("kind").asString()).isEqualTo("COPY_ONLY");
        assertThat(card.has("headline")).isFalse();
        assertThat(card.path("copy").path("state").asString()).isEqualTo("POSTED");
        assertThat(allowed(card(first))).containsExactly("WITHDRAW");
        assertNoWords(card(first));
    }

    /** The page reads no evidence for the card, so it shows only the copy. */
    @Test
    void shouldShowOnlyTheCopyOfACardWithoutEvidence() {
        var first = posted();

        var card = onThePage(first);

        assertThat(card.path("kind").asString()).isEqualTo("COPY_ONLY");
        assertThat(card.has("evidence")).isFalse();
        assertThat(card.path("copy").path("state").asString()).isEqualTo("POSTED");
    }

    /**
     * The page finds the live copies of replaced feedback in a fixed number of statements, and locks none of that history:
     * a held lock on a replaced row does not hold the page.
     */
    @Test
    void shouldReadTheCopiesOfReplacedFeedbackInFixedStatementsWithoutLockingThem() throws SQLException {
        var held = replacedWithItsOwnCopy();
        long one = pageStatements(1);
        replacedWithItsOwnCopy();
        replacedWithItsOwnCopy();

        assertThat(pageStatements(3)).isEqualTo(one);

        try (var holder = Objects.requireNonNull(
                        PostgreSQLTestContainer.ownerJdbc().getDataSource())
                .getConnection()) {
            holder.setAutoCommit(false);
            try (var lock = holder.prepareStatement("SELECT 1 FROM feedback WHERE id = ? FOR UPDATE")) {
                lock.setObject(1, held);
                lock.executeQuery().close();
            }
            var shown = new TransactionTemplate(transactionManager).execute(status -> {
                jdbc.execute("SET LOCAL lock_timeout = '2s'");
                return practicePage
                        .getOwnPracticePageFeedback(workspace.getId())
                        .size();
            });
            assertThat(shown).isEqualTo(3);
            holder.rollback();
        }
    }

    /**
     * The practice no longer shows the card unasked, so it shows only its copy. The work merged before the person's
     * restore ran, and the restore was refused: the card shows why for as long as the page shows a closed card, then
     * leaves the page.
     */
    @Test
    void shouldShowTheRefusedRestoreOnACopyOnlyCardForAsLongAsAClosedCard() {
        provider.retraction = CopyUpdateKind.EDITED;
        var first = posted();
        withEvidence(first);
        narrowTheMode();
        assertThat(onThePage(first).path("kind").asString()).isEqualTo("COPY_ONLY");
        withdrawFromThePage(first);
        assertNoWords(card(first));

        var restore = restoreAfterTheWorkMerged(first);

        var refusedCard = onThePage(first);
        assertThat(refusedCard.path("kind").asString()).isEqualTo("COPY_ONLY");
        assertThat(refusedCard.path("copy").path("state").asString()).isEqualTo("WITHDRAWN");
        assertThat(allowed(card(first))).isEmpty();
        var refused = command(first, restore);
        assertThat(refused.path("state").asString()).isEqualTo("REFUSED");
        assertThat(refused.path("reason").asString()).isEqualTo("work-moved-on");

        pastTheClosedCardTime();

        assertThat(onThePage(first).isMissingNode()).isTrue();
    }

    /**
     * The person answered the card long ago, and it stays while its copy offers a command. After a refused restore, the
     * card shows why for as long as the page shows a closed card, then leaves the page.
     */
    @Test
    void shouldShowTheRefusedRestoreOnAClosedCardForAsLongAsAClosedCard() {
        provider.retraction = CopyUpdateKind.EDITED;
        var first = posted();
        withEvidence(first);
        answeredLongAgo(first);
        withdrawFromThePage(first);
        // The page shows the words of this card, so its card read shows the words of the copy.
        assertThat(card(first).path("words").path("summary").isString()).isTrue();

        var restore = restoreAfterTheWorkMerged(first);

        var refusedCard = onThePage(first);
        assertThat(refusedCard.path("kind").asString()).isEqualTo("FEEDBACK");
        assertThat(refusedCard.path("closedAt").asString()).isNotEmpty();
        assertThat(refusedCard.path("copy").path("state").asString()).isEqualTo("WITHDRAWN");
        assertThat(allowed(card(first))).isEmpty();
        var refused = command(first, restore);
        assertThat(refused.path("state").asString()).isEqualTo("REFUSED");
        assertThat(refused.path("reason").asString()).isEqualTo("work-moved-on");

        pastTheClosedCardTime();

        assertThat(onThePage(first).isMissingNode()).isTrue();
    }

    /**
     * The send of the copy has not written yet when newer feedback on other work replaces the card. The send runs, so
     * the copy is live: the page shows its card, and the card read agrees. Neither shows the words.
     */
    @Test
    void shouldShowOnlyTheCopyOfAReplacedCardWhoseSendHasNotWrittenYet() {
        prepare(true);
        var first = page();
        withEvidence(first);
        replaceUnanswered(first, otherWork());

        var shown = onThePage(first);

        assertThat(shown.path("kind").asString()).isEqualTo("COPY_ONLY");
        assertThat(shown.path("copy").path("state").asString()).isEqualTo("STAGED");
        var card = card(first);
        assertThat(card.path("copyState").asString()).isEqualTo("STAGED");
        assertThat(allowed(card)).isEmpty();
        assertNoWords(card);
    }

    /**
     * Feedback A on the work, whose copy was never sent; B on other work; then C on the first work again, each replacing
     * the one before. C's copy took the copy lane's next generation, so A's copy walks to C's. The copy has one card: C.
     */
    @Test
    void shouldGiveTheCopyOfAChainThroughASupersededSendOneCard() {
        prepare(true);
        var first = page();
        withEvidence(first);
        var between = otherWork();
        replaceUnanswered(first, between);
        String marker = Objects.requireNonNull(children().getFirst().getWriteMarker());
        int generation = Integer.parseInt(marker.replaceAll(".* gen=([0-9]+) .*", "$1"));
        // The send plans its copy with the lane's next marker and then writes it: a marker changes only while planned.
        var newer = onAnotherReview(FeedbackState.DELIVERED, FeedbackCopyState.PLANNED);
        jdbc.update(
                "UPDATE feedback_copy SET write_marker = ? WHERE workspace_id = ? AND feedback_id = ?",
                marker.replace(" gen=" + generation + " ", " gen=" + (generation + 1) + " "),
                workspace.getId(),
                newer.getId());
        jdbc.update(
                "UPDATE feedback_copy SET state = 'POSTED', write_started_at = ?, external_ref = ?, posted_at = ?"
                        + " WHERE workspace_id = ? AND feedback_id = ?",
                Timestamp.from(AT),
                "copy-" + newer.getId(),
                Timestamp.from(AT),
                workspace.getId(),
                newer.getId());
        var newest = page(developerId, newer.getReviewId(), Instant.now());
        withEvidence(newest);
        replaceUnanswered(between, newest);
        long writes = writes();

        assertThat(card(newest).path("copyState").asString()).isEqualTo("POSTED");
        assertThat(allowed(card(newest))).containsExactly("WITHDRAW");
        assertThat(onThePage(newest).path("kind").asString()).isEqualTo("FEEDBACK");
        assertThat(onThePage(first).isMissingNode()).isTrue();
        assertThat(onThePage(between).isMissingNode()).isTrue();
        var unknown = notFound(card(path(UUID.randomUUID())));
        assertThat(notFound(card(path(first)))).isEqualTo(unknown);
        assertThat(notFound(card(path(between)))).isEqualTo(unknown);
        assertThat(writes()).isEqualTo(writes);
    }

    /**
     * Nobody read the current feedback, and its practice no longer shows feedback unasked. The page shows only its copy,
     * and showing it records no first read.
     */
    @Test
    void shouldRecordNoFirstReadForUnreadFeedbackThatShowsOnlyItsCopy() {
        var unread = unreadWithAPostedCopy();
        narrowTheMode();

        var card = onThePage(unread);

        assertThat(card.path("kind").asString()).isEqualTo("COPY_ONLY");
        assertThat(card.path("copy").path("state").asString()).isEqualTo("POSTED");
        assertNoWords(card(unread));
        var row = feedback.findById(unread).orElseThrow();
        assertThat(row.getState()).isEqualTo(FeedbackState.READY);
        assertThat(row.getDeliveredAt()).isNull();
    }

    /** The person took the copy off the work from a card that shows only the copy, and puts it back from there. */
    @Test
    void shouldPutTheWithdrawnCopyBackFromACardThatShowsOnlyTheCopy() {
        provider.retraction = CopyUpdateKind.EDITED;
        var first = posted();
        withEvidence(first);
        narrowTheMode();
        assertThat(onThePage(first).path("kind").asString()).isEqualTo("COPY_ONLY");

        withdrawAndRestore(first);

        assertThat(onThePage(first).path("kind").asString()).isEqualTo("COPY_ONLY");
        assertNoWords(card(first));
    }

    /**
     * The words missed their deadline, and the post of them was refused. Then the practice stops showing feedback on the
     * page unasked, so the card shows only the copy. The person never read those words there, so the card offers no post
     * of them, and one sent anyway is refused and writes nothing.
     */
    @Test
    void shouldOfferNoPostOfMissedWordsOnACardThatShowsOnlyTheCopy() {
        var first = missed();
        withEvidence(first);
        accepted(send(first, UUID.randomUUID(), card(first).path("revision").asString(), "POST_EXACT"));
        jdbc.update("UPDATE agent_action SET expires_at = now() - interval '1 second' WHERE id = ?", newestSend());
        ActionTestSupport.endStale(context, newestSend());
        assertThat(allowed(card(first))).containsExactly("POST_EXACT");
        narrowTheMode();

        var shown = onThePage(first);
        var card = card(first);

        assertThat(shown.path("kind").asString()).isEqualTo("COPY_ONLY");
        assertThat(shown.path("copy").path("state").asString()).isEqualTo("DEADLINE_PASSED");
        assertThat(card.path("copyState").asString()).isEqualTo("DEADLINE_PASSED");
        assertThat(allowed(card)).isEmpty();
        assertNoWords(card);
        long writes = writes();
        assertThat(rejected(send(first, UUID.randomUUID(), card.path("revision").asString(), "POST_EXACT")))
                .isEqualTo("card-command.rejected.not-allowed-now");
        assertThat(writes()).isEqualTo(writes);
        assertThat(children()).noneSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED));
    }

    /**
     * A newer send of the same person in the same copy lane outruns the send of the replaced card's copy: the fence stops
     * that send before it writes, so the copy is not live and the card leaves the page and the card read.
     */
    @Test
    void shouldDropTheReplacedCardWhoseSendWaitsWhenTheNewerGenerationIsOfTheSameLane() {
        var first = replacedWhileItsSendWaits();
        assertThat(onThePage(first).path("kind").asString()).isEqualTo("COPY_ONLY");
        long writes = writes();

        newerGeneration(developerId, true);

        assertThat(onThePage(first).isMissingNode()).isTrue();
        assertThat(notFound(card(path(first)))).isEqualTo(notFound(card(path(UUID.randomUUID()))));
        assertThat(writes()).isEqualTo(writes);
    }

    /** A newer send of another copy lane does not outrun the send of the replaced card's copy, so the card stays. */
    @Test
    void shouldKeepTheReplacedCardWhoseSendWaitsWhenTheNewerGenerationIsOfAnotherLane() {
        var first = replacedWhileItsSendWaits();

        newerGeneration(developerId, false);

        assertThat(onThePage(first).path("kind").asString()).isEqualTo("COPY_ONLY");
        assertThat(onThePage(first).path("copy").path("state").asString()).isEqualTo("STAGED");
    }

    /** A send of another person does not outrun the send of the replaced card's copy, so the card stays. */
    @Test
    void shouldKeepTheReplacedCardWhoseSendWaitsWhenTheNewerGenerationIsOfAnotherPerson() {
        var first = replacedWhileItsSendWaits();

        newerGeneration(anotherMember("Other developer"), true);

        assertThat(onThePage(first).path("kind").asString()).isEqualTo("COPY_ONLY");
        assertThat(onThePage(first).path("copy").path("state").asString()).isEqualTo("STAGED");
    }

    /** A send that started its write is not outrun by a newer generation: its write may reach the work. */
    @Test
    void shouldKeepTheReplacedCardWhoseSendStartedItsWriteWhenANewerGenerationFollows() {
        var first = replacedWhileItsSendWaits();
        jdbc.update(
                "UPDATE feedback_copy SET state = 'WRITE_STARTED', write_started_at = ?"
                        + " WHERE workspace_id = ? AND feedback_id = ?",
                Timestamp.from(AT),
                workspace.getId(),
                feedbackId);

        newerGeneration(developerId, true);

        assertThat(onThePage(first).path("kind").asString()).isEqualTo("COPY_ONLY");
        assertThat(onThePage(first).path("copy").path("state").asString()).isEqualTo("POSTING");
    }

    /** Practice-page feedback whose copy waits for its send, replaced by feedback on other work before anyone answered. */
    private UUID replacedWhileItsSendWaits() {
        prepare(true);
        var first = page();
        withEvidence(first);
        replaceUnanswered(first, otherWork());
        return first;
    }

    /**
     * A posted copy of the same work, of {@code developer}, planned with the generation after that of the first copy, in
     * its copy lane or in another one. The send plans its marker, then writes the copy.
     */
    private void newerGeneration(long developer, boolean sameLane) {
        String marker = Objects.requireNonNull(children().getFirst().getWriteMarker());
        int generation = Integer.parseInt(marker.replaceAll(".* gen=([0-9]+) .*", "$1"));
        String lane = marker.replaceAll(".* lane=([0-9a-f]{40}) .*", "$1");
        String other = lane.equals("a".repeat(40)) ? "b".repeat(40) : "a".repeat(40);
        String newer = marker.replace(" gen=" + generation + " ", " gen=" + (generation + 1) + " ")
                .replace("lane=" + lane, "lane=" + (sameLane ? lane : other));
        UUID review = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO"
                        + " review(id,workspace_id,item_id,kind,item_version,origin,status,ordered_at,created_at,version_kind,audience)"
                        + " VALUES (?,?,?,'ITEM','v1','REQUEST','RUNNING',?,?,'ITEM_REVISION','PERSONAL')",
                review,
                workspace.getId(),
                itemId,
                Timestamp.from(AT),
                Timestamp.from(AT));
        var onWork = feedback.saveAndFlush(Feedback.builder()
                .id(FeedbackIds.onWork(workspace.getId(), review, developer))
                .workspaceId(workspace.getId())
                .reviewId(review)
                .itemId(itemId)
                .developerId(developer)
                .destination(FeedbackDestination.ON_WORK)
                .state(FeedbackState.DELIVERED)
                .body("Name the failure case.")
                .createdAt(AT)
                .deliveredAt(AT)
                .build());
        summary(onWork, FeedbackCopyState.PLANNED);
        jdbc.update(
                "UPDATE feedback_copy SET write_marker = ? WHERE workspace_id = ? AND feedback_id = ?",
                newer,
                workspace.getId(),
                onWork.getId());
        jdbc.update(
                "UPDATE feedback_copy SET state = 'POSTED', write_started_at = ?, external_ref = ?, posted_at = ?"
                        + " WHERE workspace_id = ? AND feedback_id = ?",
                Timestamp.from(AT),
                "copy-" + onWork.getId(),
                Timestamp.from(AT),
                workspace.getId(),
                onWork.getId());
    }

    /**
     * The person answers the card, then a review of other work brings the practice-page feedback that replaces it, as
     * preparation does. The page keeps the replaced card for its answer.
     */
    private UUID replaceAnswered(UUID first, UUID replacement) {
        responses.saveAndFlush(FeedbackResponse.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .feedbackId(first)
                .resolution(FeedbackResolution.ADDRESSED)
                // Before the replacement came, so the page keeps the card for this answer. A replacement of today
                // keeps the answered card inside the time that the page shows a closed card.
                .createdAt(feedback.findById(replacement)
                        .orElseThrow()
                        .getCreatedAt()
                        .minusSeconds(60))
                .build());
        assertThat(supersession.replaceOpen(workspace.getId(), first, replacement))
                .isTrue();
        return replacement;
    }

    /**
     * The person withdraws the copy from the page and puts it back: each command through the card, each send settled,
     * and the page shows the card with the reverse command at every step.
     */
    private void withdrawAndRestore(UUID first) {
        withdrawFromThePage(first);
        var card = card(first);
        UUID operationId = UUID.randomUUID();

        accepted(send(first, operationId, card.path("revision").asString(), "POST_EXACT"));

        var decision = decisions
                .findByWorkspaceIdAndFeedbackIdOrderByDecidedAtDescIdDesc(workspace.getId(), feedbackId)
                .getFirst();
        assertThat(decision.getAction()).isEqualTo(FeedbackDecisionAction.RESTORE);
        assertThat(decision.getActorAccountId()).isEqualTo(developerId);
        run();
        assertThat(command(first, operationId).path("state").asString()).isEqualTo("DONE");
        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED));
        assertThat(onThePage(first).path("copy").path("state").asString()).isEqualTo("POSTED");
        assertThat(allowed(card(first))).containsExactly("WITHDRAW");
    }

    /** The person withdraws the posted copy from the card and the retraction settles; the restore is then offered. */
    private void withdrawFromThePage(UUID first) {
        assertThat(onThePage(first).path("copy").path("state").asString()).isEqualTo("POSTED");
        var card = card(first);
        assertThat(card.path("copyState").asString()).isEqualTo("POSTED");
        assertThat(allowed(card)).containsExactly("WITHDRAW");
        UUID operationId = UUID.randomUUID();

        accepted(send(first, operationId, card.path("revision").asString(), "WITHDRAW"));

        var decision = decisions
                .findByWorkspaceIdAndFeedbackIdOrderByDecidedAtDescIdDesc(workspace.getId(), feedbackId)
                .getFirst();
        assertThat(decision.getAction()).isEqualTo(FeedbackDecisionAction.WITHDRAW);
        assertThat(decision.getActorAccountId()).isEqualTo(developerId);
        assertThat(sends.findById(feedbackId).orElseThrow().getAction()).isEqualTo(FeedbackSendAction.RETRACT);
        // The card stays while its retraction runs, so the person sees the command through.
        assertThat(onThePage(first).isMissingNode()).isFalse();
        run();
        assertThat(command(first, operationId).path("state").asString()).isEqualTo("DONE");
        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.RETRACTED));
        var withdrawn = onThePage(first);
        assertThat(withdrawn.path("copy").path("state").asString()).isEqualTo("WITHDRAWN");
        assertThat(allowed(card(first))).containsExactly("POST_EXACT");
    }

    /**
     * The person asks for the copy back, but the work merged before the restore ran. The policy refuses the restore, so
     * the copy stays off the work and no restore is offered again: the copy offers no command any more.
     */
    private UUID restoreAfterTheWorkMerged(UUID first) {
        UUID operationId = UUID.randomUUID();
        accepted(send(first, operationId, card(first).path("revision").asString(), "POST_EXACT"));
        assertThat(onThePage(first).isMissingNode()).isFalse();
        // doAnswer, since when(…) would call the stub that it replaces.
        doAnswer(call -> new FeedbackCheck(
                        call.getArgument(1),
                        false,
                        FeedbackStopReason.ITEM_MERGED,
                        Instant.now(),
                        new FeedbackCheckFacts(0, 0, true, true, true, true, false, true, true, false)))
                .when(gate)
                .evaluate(any(), any());

        run();

        // The owner's connection: the app role reads a command only in the owner scope of its workspace.
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForMap(
                                "SELECT state, reason FROM card_command WHERE workspace_id=? AND operation_id=?",
                                workspace.getId(),
                                operationId))
                .containsEntry("state", "REFUSED")
                .containsEntry("reason", "WORK_MOVED_ON");
        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.RETRACTED));
        return operationId;
    }

    /** Unread practice-page feedback of the fixture's review, with evidence, whose copy is posted on the work. */
    private UUID unreadWithAPostedCopy() {
        prepare(true);
        sender.send(workspace.getId(), feedbackId);
        var unread = feedback.saveAndFlush(Feedback.builder()
                        .id(UUID.randomUUID())
                        .workspaceId(workspace.getId())
                        .reviewId(reviewId)
                        .developerId(developerId)
                        .destination(FeedbackDestination.PRACTICE_PAGE)
                        .state(FeedbackState.READY)
                        .body("Add a focused regression test.")
                        .createdAt(AT)
                        .build())
                .getId();
        withEvidence(unread);
        return unread;
    }

    /** The practice of the evidence no longer sends feedback to the page unasked. */
    private void narrowTheMode() {
        jdbc.update(
                "UPDATE practice SET feedback_mode = 'ON_REQUEST' WHERE workspace_id = ? AND id = ?",
                workspace.getId(),
                supportingResult.getPracticeId());
    }

    /** The person closed the card longer ago than the page shows a closed card. */
    private void answeredLongAgo(UUID page) {
        responses.saveAndFlush(FeedbackResponse.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .feedbackId(page)
                .resolution(FeedbackResolution.ADDRESSED)
                .createdAt(Instant.now()
                        .minus(PracticePageFeedbackService.CLOSED_CARD_STAYS)
                        .minus(Duration.ofDays(10)))
                .build());
    }

    /** The clock moves past the time that the page shows a closed card. */
    private void pastTheClosedCardTime() {
        doReturn(Instant.now()
                        .plus(PracticePageFeedbackService.CLOSED_CARD_STAYS)
                        .plusSeconds(60))
                .when(clock)
                .instant();
    }

    /** The card read of a card that shows only its copy: its state and commands, none of its words or problems. */
    private static void assertNoWords(JsonNode card) {
        assertThat(card.path("words").path("summary").isString()).isFalse();
        assertThat(card.path("words").path("notes").isEmpty()).isTrue();
        assertThat(card.path("problems").isEmpty()).isTrue();
    }

    /** Nobody answered the card when the replacement came. */
    private void replaceUnanswered(UUID first, UUID replacement) {
        assertThat(supersession.replaceOpen(workspace.getId(), first, replacement))
                .isTrue();
    }

    /** The card rests on the review's result, so the page has evidence to show it with. */
    private void withEvidence(UUID page) {
        bind(feedback.findById(page).orElseThrow(), supportingResult);
    }

    /**
     * Practice-page feedback of other work with a posted copy of its own, replaced by a review of yet other work before
     * anyone answered it.
     */
    private UUID replacedWithItsOwnCopy() {
        long item = otherItem();
        UUID review = review(item);
        var onWork = feedback.saveAndFlush(Feedback.builder()
                .id(FeedbackIds.onWork(workspace.getId(), review, developerId))
                .workspaceId(workspace.getId())
                .reviewId(review)
                .itemId(item)
                .developerId(developerId)
                .destination(FeedbackDestination.ON_WORK)
                .state(FeedbackState.DELIVERED)
                .body("Name the failure case.")
                .createdAt(AT)
                .deliveredAt(AT)
                .build());
        summary(onWork, FeedbackCopyState.POSTED);
        var first = page(developerId, review, AT);
        replaceUnanswered(first, otherWork());
        return first;
    }

    /** The statements of one page read that shows {@code cards} cards, in the writing transaction the page needs. */
    private long pageStatements(int cards) {
        var measured = statements.measure(() -> new TransactionTemplate(transactionManager)
                .execute(status -> practicePage.getOwnPracticePageFeedback(workspace.getId())));
        assertThat(Objects.requireNonNull(measured.value())).hasSize(cards);
        return measured.statements();
    }

    /** The card as the person's practice page reads it, or a missing node when the page does not show it. */
    private JsonNode onThePage(UUID id) {
        var page = json(client.get()
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/practices/feedback/practice-page")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk());
        for (var card : page) {
            if (card.path("id").asString().equals(id.toString())) return card;
        }
        return MissingNode.getInstance();
    }

    /** The practice-page feedback of the person's review of other work, which has no copy of its own yet. */
    private UUID otherWork() {
        return page(developerId, review(otherItem()), Instant.now());
    }

    private UUID page(long developer, UUID review, Instant createdAt) {
        return feedback.saveAndFlush(Feedback.builder()
                        .id(UUID.randomUUID())
                        .workspaceId(workspace.getId())
                        .reviewId(review)
                        .developerId(developer)
                        .destination(FeedbackDestination.PRACTICE_PAGE)
                        .state(FeedbackState.DELIVERED)
                        .body("Add a focused regression test.")
                        .createdAt(createdAt)
                        .deliveredAt(createdAt)
                        .build())
                .getId();
    }

    /** The source ID of the next other work; the fixture's own work has 42. */
    private long nextSourceId = 43;

    private long otherItem() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_id,created_at) VALUES (?,'scm.pull_request',?,?)"
                        + " RETURNING id",
                Long.class,
                workspace.getId(),
                nextSourceId++,
                Timestamp.from(AT)));
    }

    private UUID review(long item) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO"
                        + " review(id,workspace_id,item_id,kind,item_version,origin,status,ordered_at,created_at,version_kind,audience)"
                        + " VALUES (?,?,?,'ITEM','v1','REQUEST','RUNNING',?,?,'ITEM_REVISION','PERSONAL')",
                id,
                workspace.getId(),
                item,
                Timestamp.from(AT),
                Timestamp.from(AT));
        return id;
    }

    private static List<String> allowed(JsonNode card) {
        var allowed = new ArrayList<String>();
        card.path("allowedCommands").forEach(command -> allowed.add(command.asString()));
        return allowed;
    }

    private WebTestClient.ResponseSpec card(String path) {
        return client.get()
                .uri(path + "/card")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }

    private WebTestClient.ResponseSpec withdraw(String path) {
        return client.post()
                .uri(path + "/card/commands")
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(Map.of("operationId", UUID.randomUUID(), "revision", "0".repeat(64), "command", "WITHDRAW"))
                .exchange();
    }

    /** The current developer, as the lookup reads it from the signed-in account, is the person. */
    private void asThePerson() {
        stubbedAs(developerId);
    }

    /** The current developer is the other member, who signs in with their own token. */
    private void asTheMember(long member) {
        stubbedAs(member);
    }

    private void stubbedAs(long id) {
        when(currentDeveloper.currentDeveloperId()).thenReturn(Optional.of(id));
        when(currentDeveloper.currentDeveloperIdElseThrow()).thenReturn(id);
    }

    private WebTestClient.ResponseSpec asMember(long member, WebTestClient.RequestHeadersSpec<?> request) {
        return request.headers(headers -> headers.setBearerAuth("mock-jwt-member-" + member))
                .exchange();
    }

    private WebTestClient.RequestHeadersSpec<?> command(UUID page, String revision, String command) {
        return client.post()
                .uri(path(page) + "/card/commands")
                .bodyValue(Map.of("operationId", UUID.randomUUID(), "revision", revision, "command", command));
    }

    /** The card on the other member's own practice page, or a missing node. */
    private JsonNode onTheMembersPage(long member, UUID id) {
        var page = json(asMember(
                        member,
                        client.get()
                                .uri("/workspaces/" + workspace.getWorkspaceSlug()
                                        + "/practices/feedback/practice-page"))
                .expectStatus()
                .isOk());
        for (var card : page) {
            if (card.path("id").asString().equals(id.toString())) return card;
        }
        return MissingNode.getInstance();
    }

    /** The 404 body without what belongs to the request alone: its path, which names the ID, and its request ID. */
    private JsonNode notFound(WebTestClient.ResponseSpec response) {
        var problem = (ObjectNode) json(response.expectStatus().isNotFound());
        problem.remove("instance");
        problem.remove("requestId");
        return problem;
    }
}
