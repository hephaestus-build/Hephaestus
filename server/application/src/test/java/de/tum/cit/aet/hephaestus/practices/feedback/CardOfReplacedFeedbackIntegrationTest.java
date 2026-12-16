package de.tum.cit.aet.hephaestus.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.integration.core.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.FeedbackCardCopyState;
import de.tum.cit.aet.hephaestus.practices.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.workspace.AccountType;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The practice page keeps a replaced practice-page feedback for its answer (#6316). When its replacement reviewed other
 * work, no other card reads the copy on the first work, so the replaced card keeps the copy's state and the commands
 * that take the copy off the work and put it back (#6694).
 */
class CardOfReplacedFeedbackIntegrationTest extends AbstractCardCommandIntegrationTest {

    @Autowired
    FeedbackCardService cards;

    @Autowired
    FeedbackSupersession supersession;

    @Test
    void shouldWithdrawTheCopyOnTheFirstWorkFromTheReplacedCardWhenTheReplacementReviewedOtherWork() {
        provider.retraction = CopyUpdateKind.EDITED;
        var first = posted();
        var replacement = replaceAnswered(first, otherWork());

        var copies = cards.summaries(workspace.getId(), developerId, List.of(first, replacement));
        assertThat(copies).containsKey(first);
        assertThat(Objects.requireNonNull(copies.get(first)).state()).isEqualTo(FeedbackCardCopyState.POSTED);
        // The replacement reads the copy of its own work only, so each copy has one card.
        assertThat(Objects.requireNonNull(copies.get(replacement)).state()).isEqualTo(FeedbackCardCopyState.NONE);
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

        run();

        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.RETRACTED));
        assertThat(command(first, operationId).path("state").asString()).isEqualTo("DONE");
        assertThat(Objects.requireNonNull(cards.summaries(workspace.getId(), developerId, List.of(first))
                                .get(first))
                        .state())
                .isEqualTo(FeedbackCardCopyState.WITHDRAWN);
        // The person can put the copy back, the reverse of the withdrawal.
        var withdrawn = card(first);
        assertThat(withdrawn.path("copyState").asString()).isEqualTo("WITHDRAWN");
        assertThat(allowed(withdrawn)).containsExactly("POST_EXACT");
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

        var copies = cards.summaries(workspace.getId(), developerId, List.of(first, replacement));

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
        var othersFirst = page(other, reviewId);
        replaceAnswered(othersFirst, page(other, review(otherItem())));
        long writes = writes();

        assertThat(cards.summaries(workspace.getId(), other, List.of(first))).isEmpty();
        assertThat(cards.summaries(workspace.getId(), developerId, List.of(othersFirst)))
                .isEmpty();
        var unknown = notFound(card(path(UUID.randomUUID())));
        assertThat(notFound(card(path(othersFirst)))).isEqualTo(unknown);
        assertThat(notFound(withdraw(path(othersFirst)))).isEqualTo(unknown);
        assertThat(writes()).isEqualTo(writes);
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

        assertThat(cards.summaries(otherWorkspace.getId(), developerId, List.of(first)))
                .isEmpty();
        var unknown = notFound(card(elsewhere + UUID.randomUUID()));
        assertThat(notFound(card(elsewhere + first))).isEqualTo(unknown);
        assertThat(notFound(withdraw(elsewhere + first))).isEqualTo(unknown);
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
                // Before the replacement came, so the page keeps the card for this answer.
                .createdAt(AT.minusSeconds(60))
                .build());
        assertThat(supersession.replaceOpen(workspace.getId(), first, replacement))
                .isTrue();
        var kept = feedback
                .findReadablePracticePage(
                        workspace.getId(),
                        List.of(feedback.findById(first).orElseThrow().getDeveloperId()))
                .stream()
                .map(Feedback::getId)
                .toList();
        assertThat(kept).contains(first, replacement);
        return replacement;
    }

    /** The practice-page feedback of the person's review of other work, which has no copy of its own yet. */
    private UUID otherWork() {
        return page(review(otherItem()));
    }

    private UUID page(long developer, UUID review) {
        return feedback.saveAndFlush(Feedback.builder()
                        .id(UUID.randomUUID())
                        .workspaceId(workspace.getId())
                        .reviewId(review)
                        .developerId(developer)
                        .destination(FeedbackDestination.PRACTICE_PAGE)
                        .state(FeedbackState.DELIVERED)
                        .body("Add a focused regression test.")
                        .createdAt(AT)
                        .deliveredAt(AT)
                        .build())
                .getId();
    }

    private long otherItem() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_id,created_at) VALUES (?,'scm.pull_request',43,?)"
                        + " RETURNING id",
                Long.class,
                workspace.getId(),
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

    /** The 404 body without what belongs to the request alone: its path, which names the ID, and its request ID. */
    private JsonNode notFound(WebTestClient.ResponseSpec response) {
        var problem = (ObjectNode) json(response.expectStatus().isNotFound());
        problem.remove("instance");
        problem.remove("requestId");
        return problem;
    }
}
