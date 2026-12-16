package de.tum.cit.aet.hephaestus.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.integration.core.framework.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.integration.core.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.practices.feedback.delivery.PracticePageFeedbackRouter;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.FeedbackCardCopyState;
import de.tum.cit.aet.hephaestus.practices.feedback.page.PracticePageFeedbackService;
import de.tum.cit.aet.hephaestus.practices.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.practices.model.ResultFacts;
import de.tum.cit.aet.hephaestus.practices.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.practices.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCheckFacts;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.workspace.AccountType;
import java.sql.Timestamp;
import java.time.Clock;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.MissingNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * A replacement of other work reads no copy on the first work. So the replaced card keeps the copy's state and the
 * commands that take the copy off the work and put it back: the page keeps it for its answer, or while its copy offers
 * the person one of these commands.
 */
class CardOfReplacedFeedbackIntegrationTest extends AbstractCardCommandIntegrationTest {

    @Autowired
    FeedbackCardService cards;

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

    @MockitoSpyBean
    Clock clock;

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
     * The person answered the card. The page keeps it for that answer, so it stays after its copy offers no command any
     * more, as a card without a command.
     */
    @Test
    void shouldWithdrawAndRestoreTheCopyOnTheFirstWorkFromTheAnsweredReplacedCard() {
        provider.retraction = CopyUpdateKind.EDITED;
        var first = posted();
        withEvidence(first);
        var replacement = replaceAnswered(first, otherWork());

        var copies = cards.copies(workspace.getId(), developerId, List.of(first, replacement))
                .summaries();
        assertThat(copies).containsKey(first);
        assertThat(Objects.requireNonNull(copies.get(first)).state()).isEqualTo(FeedbackCardCopyState.POSTED);
        // The replacement reads the copy of its own work only, so each copy has one card.
        assertThat(Objects.requireNonNull(copies.get(replacement)).state()).isEqualTo(FeedbackCardCopyState.NONE);
        withdrawAndRestore(first);
        withdrawFromThePage(first);

        var restore = restoreAfterTheWorkMerged(first);

        assertThat(command(first, restore).path("reason").asString()).isEqualTo("work-moved-on");
        var card = onThePage(first);
        assertThat(card.path("copy").path("state").asString()).isEqualTo("WITHDRAWN");
        assertThat(allowed(card(first))).isEmpty();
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

    /** The replacement reviewed the same work, so its card takes the decisions on the copy there. */
    @Test
    void shouldGiveTheReplacedCardNoCopyWhenTheReplacementReviewedTheSameWork() {
        var first = posted();
        var replacement = postedOnAnotherReview();
        replaceAnswered(first, replacement);
        long writes = writes();

        var copies = cards.copies(workspace.getId(), developerId, List.of(first, replacement))
                .summaries();

        assertThat(copies).doesNotContainKey(first);
        assertThat(Objects.requireNonNull(copies.get(replacement)).state()).isEqualTo(FeedbackCardCopyState.POSTED);
        assertThat(notFound(card(path(first)))).isEqualTo(notFound(card(path(UUID.randomUUID()))));
        assertThat(notFound(withdraw(path(first)))).isEqualTo(notFound(card(path(UUID.randomUUID()))));
        assertThat(writes()).isEqualTo(writes);
    }

    @Test
    void shouldKeepTheReplacedCardFromAnotherPerson() {
        var first = posted();
        replaceAnswered(first, otherWork());
        long other = anotherMember("Other developer");
        var othersFirst = page(other, reviewId, AT);
        replaceAnswered(othersFirst, page(other, review(otherItem()), Instant.now()));
        long writes = writes();

        assertThat(cards.copies(workspace.getId(), other, List.of(first)).summaries())
                .isEmpty();
        assertThat(cards.copies(workspace.getId(), developerId, List.of(othersFirst))
                        .summaries())
                .isEmpty();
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
        assertThat(cards.copies(workspace.getId(), member, List.of(first)).summaries())
                .isEmpty();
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

        assertThat(cards.copies(otherWorkspace.getId(), developerId, List.of(first))
                        .summaries())
                .isEmpty();
        var unknown = notFound(card(elsewhere + UUID.randomUUID()));
        assertThat(notFound(card(elsewhere + first))).isEqualTo(unknown);
        assertThat(notFound(withdraw(elsewhere + first))).isEqualTo(unknown);
        assertThat(writes()).isEqualTo(writes);
    }

    /** Nobody answered the card, so only the copy on the first work keeps it on the page, and only while it can act. */
    @Test
    void shouldKeepTheUnansweredReplacedCardOnThePageWhileItsCopyOffersACommand() {
        provider.retraction = CopyUpdateKind.EDITED;
        var first = posted();
        withEvidence(first);
        replaceUnanswered(first, otherWork());
        withdrawAndRestore(first);
        withdrawFromThePage(first);

        var restore = restoreAfterTheWorkMerged(first);

        // The page shows why the restore was refused for as long as it shows a closed card.
        assertThat(onThePage(first).path("copy").path("state").asString()).isEqualTo("WITHDRAWN");
        assertThat(allowed(card(first))).isEmpty();
        var refused = command(first, restore);
        assertThat(refused.path("state").asString()).isEqualTo("REFUSED");
        assertThat(refused.path("reason").asString()).isEqualTo("work-moved-on");

        doReturn(Instant.now()
                        .plus(PracticePageFeedbackService.CLOSED_CARD_STAYS)
                        .plusSeconds(60))
                .when(clock)
                .instant();

        assertThat(onThePage(first).isMissingNode()).isTrue();
        assertThat(cards.copies(workspace.getId(), developerId, List.of(first)).summaries())
                .isEmpty();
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
        assertThat(cards.copies(workspace.getId(), developerId, List.of(first)).summaries())
                .isEmpty();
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
        assertThat(cards.copies(workspace.getId(), developerId, List.of(first)).summaries())
                .isEmpty();
        assertThat(notFound(withdraw(path(first)))).isEqualTo(notFound(card(path(UUID.randomUUID()))));
    }

    @Test
    void shouldLeaveTheUnansweredReplacedCardOffThePageWhenTheReplacementReviewedTheSameWork() {
        var first = posted();
        withEvidence(first);
        var replacement = postedOnAnotherReview();
        replaceUnanswered(first, replacement);
        long writes = writes();

        assertThat(onThePage(first).isMissingNode()).isTrue();
        var copies = cards.copies(workspace.getId(), developerId, List.of(first, replacement))
                .summaries();
        assertThat(copies).doesNotContainKey(first);
        assertThat(Objects.requireNonNull(copies.get(replacement)).state()).isEqualTo(FeedbackCardCopyState.POSTED);
        assertThat(notFound(withdraw(path(first)))).isEqualTo(notFound(card(path(UUID.randomUUID()))));
        assertThat(writes()).isEqualTo(writes);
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
                .evaluate(any(), any(), anyBoolean());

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

    /** Nobody answered the card when the replacement came. */
    private void replaceUnanswered(UUID first, UUID replacement) {
        assertThat(supersession.replaceOpen(workspace.getId(), first, replacement))
                .isTrue();
    }

    /** The card rests on the review's result, so the page has evidence to show it with. */
    private void withEvidence(UUID page) {
        bind(feedback.findById(page).orElseThrow(), supportingResult);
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
