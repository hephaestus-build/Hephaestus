package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.PracticePageFeedbackRouter;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.PracticePageFeedbackService;
import de.tum.cit.aet.hephaestus.mentor.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.AnsweredProblems;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ReviewHistoryStartRows;
import de.tum.cit.aet.hephaestus.testconfig.SpiedClock;
import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.RecipientWork;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.StatusAssertions;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.MissingNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Each live copy on the person's work has one card on their practice page, and the copy decides which. A replaced card
 * keeps the copy that no newer card reads. The page keeps a replaced card with its words for its answer, and otherwise
 * shows only its copy while the copy is on the work or on its way there.
 */
class CardOfReplacedFeedbackIntegrationTest extends AbstractFeedbackCardIntegrationTest {

    @Autowired
    PracticePageFeedbackService practicePage;

    @Autowired
    SqlStatementCounter statements;

    @Autowired
    SqlRequestTrace homeRequests;

    @Autowired
    ReviewIntegrationData homeReviews;

    @Autowired
    PracticeModelTestFixtures homeFixtures;

    @Autowired
    FeedbackSupersession supersession;

    @Autowired
    AnsweredProblems answeredProblems;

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

    /** The person answered the card, so the page keeps it for that answer, also when an earlier release withdrew its copy. */
    @Test
    void shouldKeepTheAnsweredReplacedCardWithItsCopyAlsoWhenTheCopyWasWithdrawn() {
        var first = posted();
        withEvidence(first);
        var replacement = replaceAnswered(first, otherWork());

        var replaced = onThePage(first);
        assertThat(replaced.path("kind").asString()).isEqualTo("REPLACED");
        assertThat(replaced.path("headline").asString()).isNotEmpty();
        assertThat(replaced.path("copy").path("state").asString()).isEqualTo("POSTED");
        // The replacement reads the copy of its own work only, so each copy has one card.
        assertThat(card(replacement).path("copyState").asString()).isEqualTo("NONE");

        withdraw();
        run();

        var card = onThePage(first);
        assertThat(card.path("kind").asString()).isEqualTo("REPLACED");
        assertThat(card.path("copy").path("state").asString()).isEqualTo("WITHDRAWN");
    }

    /** The start limits what a review reads, not which card it replaces. */
    @Test
    void shouldReplaceTheCardOfAReviewFromBeforeTheHistoryStart() {
        var first = posted();
        withEvidence(first);
        ReviewHistoryStartRows.set(jdbc, Instant.now());

        var replacement = replaceAnswered(first, otherWork());

        assertThat(feedback.findById(replacement).orElseThrow().getReplacesId()).isEqualTo(first);
        assertThat(onThePage(first).path("kind").asString()).isEqualTo("REPLACED");
        assertThat(onThePage(first).path("copy").path("state").asString()).isEqualTo("POSTED");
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
        assertThat(card(replacement).path("copyState").asString()).isEqualTo("POSTED");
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
        assertThat(writes()).isEqualTo(writes);
    }

    /**
     * Another member of the workspace, signed in as themselves, asks for the person's replaced card. The current developer
     * is that member for each of their requests, so a read that took the person from anywhere else would show the card.
     */
    @Test
    void shouldNotGiveAnotherMemberTheReplacedCard() {
        var first = posted();
        withEvidence(first);
        replaceUnanswered(first, otherWork());
        long member = anotherMember("Second member");
        assertThat(onThePage(first).isMissingNode()).isFalse();

        asTheMember(member);

        var unknown = notFound(asMember(member, client.get().uri(path(UUID.randomUUID()) + "/card")));
        assertThat(notFound(asMember(member, client.get().uri(path(first) + "/card"))))
                .isEqualTo(unknown);
        assertThat(onTheMembersPage(member, first).isMissingNode()).isTrue();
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
        assertThat(writes()).isEqualTo(writes);
    }

    @Test
    void shouldPreviewTheCleanRunWithoutReadingTheCard() {
        var id = unreadWithAPostedCopy();
        var preview = json(client.get()
                .uri("/user/home/feedback")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk());

        assertThat(preview.path("page").path("content")).anySatisfy(row -> {
            var card = row.path("feedback");
            assertThat(card.path("id").asString()).isEqualTo(id.toString());
            assertThat(card.path("isNew").asBoolean()).isTrue();
            assertThat(card.path("open").asBoolean()).isTrue();
            var pattern = card.path("pattern");
            assertThat(pattern.isObject()).isTrue();
            assertThat(pattern.path("cleanCount").asInt()).isZero();
            assertThat(pattern.path("cleanNeeded").asInt()).isEqualTo(3);
        });
        assertThat(feedback.findById(id).orElseThrow().getDeliveredAt()).isNull();
    }

    @Test
    void shouldMarkOnlyVisibleFeedbackSeenWithoutDeliveringIt() {
        var id = unreadWithAPostedCopy();
        var stranger = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        jdbc.update(
                "UPDATE feedback SET person_account_id=? WHERE workspace_id=? AND id=?",
                anotherMember("Another person"),
                workspace.getId(),
                stranger.getId());

        assertThat(homeActivity().path("hasNew").asBoolean()).isTrue();
        markSeen(Collections.nCopies(26, id)).isBadRequest();
        assertThat(feedback.findById(id).orElseThrow().getSeenAt()).isNull();
        markSeen(List.of(stranger.getId(), UUID.randomUUID())).isNoContent();
        assertThat(homeActivity().path("hasNew").asBoolean()).isTrue();
        markSeen(List.of(id, feedbackId)).isNoContent();
        assertThat(homeActivity().path("hasNew").asBoolean()).isFalse();
        var read = feedback.findById(id).orElseThrow();
        assertThat(read.getDeliveredAt()).isNull();
        assertThat(read.getSeenAt()).isNotNull();
        markSeen(List.of(id)).isNoContent();
        assertThat(feedback.findById(id).orElseThrow().getSeenAt()).isEqualTo(read.getSeenAt());
        assertThat(feedback.findById(stranger.getId()).orElseThrow().getSeenAt())
                .isNull();
    }

    @Test
    void shouldFilterTheVisibleCardsBeforePagingAndCountOnlyMatches() {
        var page = unreadWithAPostedCopy();
        withEvidence(feedbackId);
        client.put()
                .uri(path(feedbackId) + "/answer")
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(Map.of("resolution", "ADDRESSED", "note", "Added the example"))
                .exchange()
                .expectStatus()
                .isOk();
        String query = "/user/home/feedback?view=CLOSED&size=1&work=" + itemId
                + "&destination=ON_WORK&response=ADDRESSED&workspace=" + workspace.getWorkspaceSlug();
        var result = homeRead(client, query + "&respondedSince=2000-01-01T00:00:00Z", developerId);
        assertThat(result.path("page").path("content")).hasSize(1);
        assertThat(result.at("/page/content/0/feedback/id").asString()).isEqualTo(feedbackId.toString());
        assertThat(result.at("/page/content/0/feedback/isNew").asBoolean()).isFalse();
        assertThat(result.at("/scopes/0/summary/closed").asInt()).isEqualTo(1);
        assertThat(result.at("/scopes/0/summary/total").asInt()).isEqualTo(1);
        assertThat(homeRead(client, query + "&respondedSince=2999-01-01T00:00:00Z", developerId)
                        .at("/page/content"))
                .isEmpty();
        var open = homeRead(
                client,
                "/user/home/feedback?view=OPEN&destination=PRACTICE_PAGE&response=UNANSWERED&work=" + itemId,
                developerId);
        assertThat(open.at("/page/content/0/feedback/id").asString()).isEqualTo(page.toString());
    }

    @Test
    void shouldKeepUnansweredFeedbackOpenForThirtyDaysFromDeliveryOnFinishedWork() {
        unreadWithAPostedCopy();
        withEvidence(feedbackId);
        var delivered = feedback.findById(feedbackId).orElseThrow().getDeliveredAt();
        var expires = Objects.requireNonNull(delivered).plus(Duration.ofDays(30));
        doReturn(expires.minusSeconds(1)).when(clock).instant();
        var initial = homeFeedback(feedbackId);
        assertThat(initial.path("open").asBoolean()).isTrue();
        assertThat(initial.path("isNew").asBoolean()).isTrue();

        doAnswer(call -> new RecipientWork.Facts(
                        Set.copyOf(call.<Collection<Long>>getArgument(2)), Map.of(itemId, AT.plusSeconds(60))))
                .when(recipientWork)
                .read(anyLong(), anyLong(), anyCollection());
        var recent = homeFeedback(feedbackId);
        assertThat(recent.path("open").asBoolean()).isTrue();
        assertThat(recent.path("isNew").asBoolean()).isTrue();

        doReturn(expires).when(clock).instant();
        var finished = homeFeedback(feedbackId);
        assertThat(finished.path("open").asBoolean()).isFalse();
        assertThat(finished.path("isNew").asBoolean()).isFalse();
        assertThat(finished.path("closedState").asString()).isEqualTo("WORK_FINISHED");
        markSeen(List.of(feedbackId)).isNoContent();
        assertThat(feedback.findById(feedbackId).orElseThrow().getSeenAt()).isNull();
    }

    @Test
    void shouldHideFeedbackThatAnErasureFrozeSeparatelyFromItsResult() {
        var id = unreadWithAPostedCopy();
        assertThat(homeFeedback(id).path("id").asString()).isEqualTo(id.toString());
        var request = UUID.randomUUID();
        PostgreSQLTestContainer.ownerJdbc().update("""
                INSERT INTO person_data_request
                    (id, completed_json, counts_json, created_at, expires_at, state, version, selections_json)
                VALUES (?, '{}', '{}', now(), now(), 'FAILED', 0,
                        jsonb_build_object('feedback', jsonb_build_object('rows', jsonb_build_array(
                            jsonb_build_object('columns', jsonb_build_object('id', CAST(? AS text))))))::text)
                """, request, id);
        try {
            assertThat(homeFeedback(id).isMissingNode()).isTrue();
            readStatus(id).isNotFound();
            markSeen(List.of(id)).isNoContent();
            assertThat(feedback.findById(id).orElseThrow().getSeenAt()).isNull();
            assertThat(onThePage(id).isMissingNode()).isTrue();
        } finally {
            PostgreSQLTestContainer.ownerJdbc().update("DELETE FROM person_data_request WHERE id=?", request);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"replaced", "withdrawn", "removed"})
    void shouldKeepOnlyThePersonsAnswerAfterTheCommentGoesAway(String change) {
        unreadWithAPostedCopy();
        withEvidence(feedbackId);
        assertThat(homeFeedback(feedbackId).path("isNew").asBoolean()).isTrue();
        client.put()
                .uri(path(feedbackId) + "/answer")
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(Map.of("resolution", "DISAGREE", "note", "This change was already covered."))
                .exchange()
                .expectStatus()
                .isOk();

        switch (change) {
            case "replaced" ->
                jdbc.update(
                        "UPDATE feedback SET state='REPLACED' WHERE workspace_id=? AND id=?",
                        workspace.getId(),
                        feedbackId);
            case "withdrawn" -> withdraw();
            case "removed" -> {
                client.post()
                        .uri(path(feedbackId) + "/comment-removal")
                        .headers(TestAuthUtils.withCurrentUser())
                        .exchange()
                        .expectStatus()
                        .isNoContent();
                run();
            }
            default -> throw new IllegalArgumentException(change);
        }

        var preview = homeFeedback(feedbackId);
        assertThat(preview.path("id").asString()).isEqualTo(feedbackId.toString());
        assertThat(preview.path("open").asBoolean()).isFalse();
        assertThat(preview.path("isNew").asBoolean()).isFalse();
        var opened = json(client.post()
                .uri(path(feedbackId).replace("/practices/feedback/", "/practices/feedback/practice-page/") + "/read")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk());
        assertThat(opened.path("body").isNull()).isTrue();
        assertThat(opened.path("evidence").isEmpty()).isTrue();
        assertThat(opened.path("response").path("comment").asString()).isEqualTo("This change was already covered.");
    }

    @Test
    void shouldHideTheCardWhenItsRecipientLosesCurrentAccessToTheWork() {
        var id = unreadWithAPostedCopy();
        assertThat(homeFeedback(id).isMissingNode()).isFalse();
        doReturn(new RecipientWork.Facts(Set.of(), Map.of()))
                .when(recipientWork)
                .read(anyLong(), anyLong(), anyCollection());
        assertThat(homeActivity().path("hasNew").asBoolean()).isFalse();
        assertThat(homeFeedback(id).isMissingNode()).isTrue();
        readStatus(id).isNotFound();
        markSeen(List.of(id)).isNoContent();
        assertThat(feedback.findById(id).orElseThrow().getSeenAt()).isNull();
        assertThat(onThePage(id).isMissingNode()).isTrue();
    }

    @Test
    void shouldPageFiveHundredFeedbackAcrossTwentyWorkspacesWithinTheStatementBudget() {
        var kind = new ItemKind("docs.document");
        var definition = DefinitionTestFixtures.definition(kind, "Explain the change", "Name why it changed.", null);
        var own = homeReviews.scenario(kind, definition);
        long person = Objects.requireNonNull(own.account().getId());
        var at = Instant.now().minusSeconds(1_000);
        for (int space = 0; space < 20; space++) {
            var scenario = space == 0 ? own : homeReviews.scenario(kind, definition);
            if (space != 0)
                workspaceMembershipService.createMembership(scenario.workspace(), person, WorkspaceRole.MEMBER);
            var scoped = new ReviewIntegrationData.Scenario(
                    scenario.workspace(), own.account(), scenario.practice(), scenario.item());
            for (int card = 0; card < 25; card++) {
                var work = homeReviews.onOtherWork(scoped);
                var time = at.plusSeconds(space * 25L + card);
                var result = homeReviews.result(work, ResultOutcome.NOT_MET, time);
                homeFixtures.feedback(
                        result, FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, "Name what changed.", time);
            }
        }

        var first = homeRequests.measure(client, http -> homeRead(http, "/user/home/feedback?size=1000", person));
        var firstPage = first.value().path("page");
        assertThat(first.value().path("unavailable")).isEmpty();
        assertThat(firstPage.path("content")).hasSize(100);
        assertThat(first.statements()).isLessThanOrEqualTo(580);
        var cursor = firstPage.path("nextCursor").asString();
        assertThat(cursor).isNotBlank();
        var second = homeRequests.measure(
                client, http -> homeRead(http, "/user/home/feedback?size=100&cursor=" + cursor, person));
        assertThat(second.value().path("page").path("content"))
                .hasSize(100)
                .doesNotContainAnyElementsOf(firstPage.path("content"));
        assertThat(second.statements()).isLessThanOrEqualTo(580);

        var activity = homeRequests.measure(client, http -> homeRead(http, "/user/home/activity", person));
        assertThat(activity.value().path("hasNew").asBoolean()).isTrue();
        assertThat(activity.value().path("unavailable")).isEmpty();
        assertThat(activity.sql()).anyMatch(statement -> statement.contains("f.seen_at IS NULL"));
        assertThat(activity.statements()).isLessThanOrEqualTo(50);
    }

    private JsonNode homeRead(WebTestClient http, String path, long person) {
        return json(http.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + person))
                .exchange()
                .expectStatus()
                .isOk());
    }

    private JsonNode homeFeedback(UUID id) {
        var response = json(client.get()
                .uri("/user/home/feedback")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk());
        for (var entry : response.path("page").path("content")) {
            var card = entry.path("feedback");
            if (card.path("id").asString().equals(id.toString())) return card;
        }
        return MissingNode.getInstance();
    }

    private JsonNode homeActivity() {
        return json(client.get()
                .uri("/user/home/activity")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk());
    }

    private StatusAssertions markSeen(List<UUID> ids) {
        return client.post()
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/practices/feedback/practice-page/seen")
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(Map.of("ids", ids))
                .exchange()
                .expectStatus();
    }

    private StatusAssertions readStatus(UUID id) {
        return client.post()
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/practices/feedback/practice-page/" + id
                        + "/read")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus();
    }

    /**
     * Nobody answered the card, so the page shows only its copy, and only while the copy is on the work. A withdrawal of
     * an earlier release whose send still waits leaves the card until the send took the copy off the work.
     */
    @Test
    void shouldKeepTheUnansweredReplacedCardOnThePageWhileItsCopyIsOnTheWork() {
        var first = posted();
        withEvidence(first);
        replaceUnanswered(first, otherWork());
        var oldCard = onThePage(first);
        assertThat(oldCard.path("kind").asString()).isEqualTo("COPY_ONLY");
        assertThat(json(client.post()
                        .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/practices/feedback/practice-page/"
                                + first + "/read")
                        .headers(TestAuthUtils.withCurrentUser())
                        .exchange()
                        .expectStatus()
                        .isOk()))
                .isEqualTo(oldCard);
        var home = json(client.get()
                .uri("/user/home/feedback")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk());
        assertThat(home.path("page").path("content")).anySatisfy(row -> {
            var copy = row.path("feedback");
            assertThat(copy.path("id").asString()).isEqualTo(first.toString());
            assertThat(copy.path("isNew").asBoolean()).isFalse();
            assertThat(copy.path("open").asBoolean()).isFalse();
            assertThat(copy.path("closedState").asString()).isEqualTo("COPY_ONLY");
            assertThat(copy.path("pattern").isNull() || copy.path("pattern").isMissingNode())
                    .isTrue();
            assertThat(copy.path("workItemId").asString())
                    .isEqualTo(oldCard.path("item").path("id").asString());
        });

        withdraw();

        assertThat(onThePage(first).path("copy").path("state").asString()).isEqualTo("POSTED");
        run();
        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.RETRACTED));
        assertThat(onThePage(first).isMissingNode()).isTrue();
        assertThat(notFound(card(path(first)))).isEqualTo(notFound(card(path(UUID.randomUUID()))));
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

    /** The copy never reached the work and has no send any more, so nothing keeps the card. */
    @Test
    void shouldLeaveTheUnansweredReplacedCardOffThePageWhenItsCopyMissedItsDeadline() {
        var first = missed();
        withEvidence(first);
        assertThat(onThePage(first).isMissingNode()).isFalse();
        replaceUnanswered(first, otherWork());

        assertThat(onThePage(first).isMissingNode()).isTrue();
        assertThat(notFound(card(path(first)))).isEqualTo(notFound(card(path(UUID.randomUUID()))));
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
                .itemKind("scm.pull_request")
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
        assertThat(onThePage(newest).path("kind").asString()).isEqualTo("FEEDBACK");
        assertThat(onThePage(newest).path("copy").path("state").asString()).isEqualTo("POSTED");
        assertThat(onThePage(first).isMissingNode()).isTrue();
        assertThat(onThePage(between).isMissingNode()).isTrue();
        var unknown = notFound(card(path(UUID.randomUUID())));
        assertThat(notFound(card(path(first)))).isEqualTo(unknown);
        assertThat(notFound(card(path(between)))).isEqualTo(unknown);
        assertThat(writes()).isEqualTo(writes);
    }

    /**
     * The first review of the work posted a copy, with a card for one practice. A later review of the same work has a card
     * for another practice and edited that copy in place. Both cards are current, and both walk to the edit. The later
     * card shows the copy as posted. The first card says "A later review of this work updated the copy".
     */
    @Test
    void shouldShowTheCopyThatALaterReviewEditedAsPostedOnTheLaterCardOnly() {
        var edited = editedByALaterReview();
        long writes = writes();

        var earlier = card(edited.first());
        assertThat(earlier.path("copyState").asString()).isEqualTo("UPDATED_LATER");
        assertThat(onThePage(edited.first()).path("copy").path("state").asString())
                .isEqualTo("UPDATED_LATER");

        var owner = card(edited.newest());
        assertThat(owner.path("copyState").asString()).isEqualTo("POSTED");
        assertThat(onThePage(edited.newest()).path("copy").path("state").asString())
                .isEqualTo("POSTED");
        assertThat(writes()).isEqualTo(writes);
    }

    /**
     * An admin withdrew the later card in an earlier release, and a withdrawn card does not show the copy. The earlier
     * card keeps it.
     */
    @Test
    void shouldKeepTheCopyOnTheEarlierCardWhenTheLaterCardIsWithdrawn() {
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
        assertThat(onThePage(edited.first()).path("copy").path("state").asString())
                .isEqualTo("POSTED");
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
                .itemKind("scm.pull_request")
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

        assertThat(card.propertyNames())
                .containsExactlyInAnyOrder("kind", "id", "item", "preparedAt", "copy", "disagreeWith");
        assertThat(card.path("kind").asString()).isEqualTo("COPY_ONLY");
        assertThat(card.path("item").path("id").asString()).isEqualTo(String.valueOf(itemId));
        assertThat(card.path("copy").path("state").asString()).isEqualTo("POSTED");
        assertNoWords(card(unread));
        var row = feedback.findById(unread).orElseThrow();
        assertThat(row.getState()).isEqualTo(FeedbackState.REPLACED);
        assertThat(row.getDeliveredAt()).isNull();
    }

    @Test
    void shouldReadTheAnswerAndRemoveTheCopyWhenEvidenceIsNoLongerAvailable() {
        var unread = unreadWithAPostedCopy();
        doReturn(Set.of()).when(resultVisibility).permitsShown(anyLong(), anyCollection(), any(SourceUsePurpose.class));
        var onWork = disagreeWith(unread);
        readStatus(feedbackId).isNotFound();
        var current = json(response(feedbackId).expectStatus().isOk());
        assertThat(current.path("resolution").isNull()).isTrue();
        assertThat(disagree(onWork)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(json(response(feedbackId).expectStatus().isOk())
                        .path("resolution")
                        .asString())
                .isEqualTo("DISAGREE");
        run();
        assertThat(provider.physical).isEmpty();
    }

    private WebTestClient.ResponseSpec response(UUID id) {
        return client.get()
                .uri(path(id) + "/response")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }

    /** The person answers the feedback on the work. The card's own feedback, which nobody read, gets no answer. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRemoveTheCommentsWhenThePersonDisagreesWithACardThatShowsOnlyItsCopy(boolean replaced) {
        var unread = unreadWithAPostedCopy();
        if (replaced) replaceUnanswered(unread, otherWork());
        else narrowTheMode();
        var problem = problems.findByWorkspaceIdAndResultIdInOrderByResultIdAscPositionAsc(
                        workspace.getId(), List.of(supportingResult.getId()))
                .getFirst()
                .getId();
        jdbc.update("UPDATE problem SET key = 'cover-failure' WHERE id = ?", problem);
        assertThat(answeredForALaterReview(problem)).isEmpty();

        assertThat(disagree(disagreeWith(unread))).isEqualTo(HttpStatus.NO_CONTENT);
        run();

        assertThat(provider.physical).isEmpty();
        assertThat(answeredForALaterReview(problem)).containsExactly(problem);
        assertThat(onThePage(unread).isMissingNode()).isTrue();
        assertThat(feedback.findById(unread).orElseThrow().getDeliveredAt()).isNull();
        assertThat(responses.findCurrent(workspace.getId(), unread)).isEmpty();
    }

    private Set<UUID> answeredForALaterReview(UUID problem) {
        return answeredProblems.answered(
                workspace.getId(), developerId, List.of(problem), Instant.now().plusSeconds(60), UUID.randomUUID());
    }

    @Test
    void shouldKeepTheCardWhenTheRemovalFailsUntilThePersonAsksAgain() {
        var unread = unreadWithAPostedCopy();
        replaceUnanswered(unread, otherWork());
        provider.deletion = CopyUpdateKind.TRANSIENT;
        assertThat(disagree(disagreeWith(unread))).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(onThePage(unread).path("copy").path("state").asString()).isEqualTo("REMOVAL_ASKED");
        assertThat(onThePage(unread).path("disagreeWith").isNull())
                .as("the removal still runs")
                .isTrue();
        jdbc.update("UPDATE agent_action SET attempts = max_attempts - 1 WHERE operation = 'RETRACT'");
        run();
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);

        assertThat(onThePage(unread).path("copy").path("state").asString()).isEqualTo("REMOVAL_ASKED");

        provider.deletion = CopyUpdateKind.GONE;
        assertThat(disagree(disagreeWith(unread))).isEqualTo(HttpStatus.NO_CONTENT);
        run();

        assertThat(provider.physical).isEmpty();
        assertThat(onThePage(unread).isMissingNode()).isTrue();
    }

    /** An answer would be refused. The card does not say why it offers none: somebody else can have withdrawn it. */
    @Test
    void shouldOfferNoDisagreementWithFeedbackThatWasWithdrawnBefore() {
        var unread = unreadWithAPostedCopy();
        replaceUnanswered(unread, otherWork());
        provider.updateFailure = Failure.BEFORE_CREATE;
        provider.retraction = CopyUpdateKind.TRANSIENT;
        withdraw();
        jdbc.update("UPDATE agent_action SET attempts = max_attempts - 1 WHERE operation = 'RETRACT'");
        run();

        var card = onThePage(unread);

        assertThat(card.path("copy").path("state").asString()).isEqualTo("POSTED");
        assertThat(card.path("copy").path("removable").asBoolean()).isFalse();
        assertThat(card.path("disagreeWith").isNull()).isTrue();
        assertThat(disagree(feedbackId.toString())).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void shouldNotLetAnotherMemberRemoveTheCommentsOfACardThatShowsOnlyItsCopy() {
        var unread = unreadWithAPostedCopy();
        replaceUnanswered(unread, otherWork());
        String onWork = disagreeWith(unread);
        asTheMember(anotherMember("Second member"));

        response(feedbackId).expectStatus().isNotFound();
        assertThat(disagree(onWork)).isEqualTo(HttpStatus.NOT_FOUND);

        assertThat(children())
                .allSatisfy(copy -> assertThat(copy.getRemovalAskedAt()).isNull());
    }

    /** The feedback that the card's disagreement answers, as the page names it. */
    private String disagreeWith(UUID card) {
        String onWork = onThePage(card).path("disagreeWith").asString();
        assertThat(onWork).isEqualTo(feedbackId.toString());
        return onWork;
    }

    private HttpStatusCode disagree(String onWork) {
        var answer = client.put()
                .uri(path(UUID.fromString(onWork)) + "/answer")
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(new FeedbackResponseController.FeedbackAnswerRequestDTO(FeedbackResolution.DISAGREE, null))
                .exchange()
                .returnResult(Void.class)
                .getStatus();
        if (!answer.is2xxSuccessful()) return answer;
        return client.post()
                .uri(path(UUID.fromString(onWork)) + "/comment-removal")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .returnResult(Void.class)
                .getStatus();
    }

    /** The person closed the card long ago, but its copy is still on the work, so the card stays. */
    @Test
    void shouldKeepAClosedCardPastItsTimeWhileItsCopyIsOnTheWork() {
        var first = posted();
        withEvidence(first);
        answeredLongAgo(first);

        var card = onThePage(first);

        assertThat(card.path("kind").asString()).isEqualTo("FEEDBACK");
        assertThat(card.path("closedAt").asString()).isNotEmpty();
        assertThat(card.path("copy").path("state").asString()).isEqualTo("POSTED");
    }

    /** The practice no longer shows the page unasked, so the card keeps only its copy. */
    @Test
    void shouldShowOnlyTheCopyWhenThePracticeNoLongerShowsTheCard() {
        var first = posted();
        withEvidence(first);
        narrowTheMode();

        var card = onThePage(first);

        assertThat(card.path("kind").asString()).isEqualTo("COPY_ONLY");
        assertThat(card.has("headline")).isFalse();
        assertThat(card.path("copy").path("state").asString()).isEqualTo("POSTED");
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

    /** The person closed the card long ago. Once its copy is off the work, nothing keeps the card on the page. */
    @Test
    void shouldDropAClosedCardPastItsTimeOnceItsCopyIsOffTheWork() {
        var first = posted();
        withEvidence(first);
        answeredLongAgo(first);
        withdraw();
        assertThat(onThePage(first).path("kind").asString()).isEqualTo("FEEDBACK");

        run();

        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.RETRACTED));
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
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET write_marker = ? WHERE workspace_id = ? AND owner_id = ?",
                        marker.replace(" gen=" + generation + " ", " gen=" + (generation + 1) + " "),
                        workspace.getId(),
                        newer.getId());
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET state = 'POSTED', write_started_at = ?, external_ref = ?, posted_at = ?"
                                + " WHERE workspace_id = ? AND owner_id = ?",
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
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET state = 'WRITE_STARTED', write_started_at = ?"
                                + " WHERE workspace_id = ? AND owner_id = ?",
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
                        + " review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,created_at,version_kind,audience)"
                        + " VALUES (?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),'ITEM','v1','REQUEST','RUNNING',?,?,'ITEM_REVISION','PERSONAL')",
                review,
                workspace.getId(),
                itemId,
                itemId,
                workspace.getId(),
                Timestamp.from(AT),
                Timestamp.from(AT));
        var onWork = feedback.saveAndFlush(Feedback.builder()
                .id(FeedbackIds.onWork(workspace.getId(), review, developer))
                .workspaceId(workspace.getId())
                .reviewId(review)
                .itemKind("scm.pull_request")
                .itemId(itemId)
                .developerId(developer)
                .destination(FeedbackDestination.ON_WORK)
                .state(FeedbackState.DELIVERED)
                .body("Name the failure case.")
                .createdAt(AT)
                .deliveredAt(AT)
                .build());
        summary(onWork, FeedbackCopyState.PLANNED);
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET write_marker = ? WHERE workspace_id = ? AND owner_id = ?",
                        newer,
                        workspace.getId(),
                        onWork.getId());
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET state = 'POSTED', write_started_at = ?, external_ref = ?, posted_at = ?"
                                + " WHERE workspace_id = ? AND owner_id = ?",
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

    /** The card read of a card that shows only its copy: its state, none of its words or problems. */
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
                .itemKind("scm.pull_request")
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
                        + " review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,created_at,version_kind,audience)"
                        + " VALUES (?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),'ITEM','v1','REQUEST','RUNNING',?,?,'ITEM_REVISION','PERSONAL')",
                id,
                workspace.getId(),
                item,
                item,
                workspace.getId(),
                Timestamp.from(AT),
                Timestamp.from(AT));
        return id;
    }

    private WebTestClient.ResponseSpec card(String path) {
        return client.get()
                .uri(path + "/card")
                .headers(TestAuthUtils.withCurrentUser())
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
