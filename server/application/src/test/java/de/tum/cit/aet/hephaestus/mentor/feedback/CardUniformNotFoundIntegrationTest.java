package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The card read and its commands answer every feedback that is not the caller's own practice feedback on work with one
 * 404, and so do an unknown command and an unknown problem of the caller's own card.
 */
@WithAdminUser
class CardUniformNotFoundIntegrationTest extends AbstractFeedbackIntegrationTest {

    @Autowired
    WebTestClient client;

    @Autowired
    FeedbackCardService cards;

    @Test
    void shouldAnswerTheSameNotFoundForEveryFeedbackThatIsNotTheCallersOwnOnWork() {
        var own = page(workspace.getId(), developerId, reviewId);
        assertThat(status(own)).isEqualTo(200);

        long other = Objects.requireNonNull(persistAccount("Other developer").getId());
        jdbc.update(
                "INSERT INTO"
                        + " membership(workspace_id,account_id,role,joined_at,review_selected,hidden,public_activity_seen)"
                        + " VALUES (?,?,'MEMBER',now(),false,false,false)",
                workspace.getId(),
                other);
        var anotherPersons = page(workspace.getId(), other, reviewId);

        var otherWorkspace = createWorkspace(
                "card-other", "Card other", "card-other-org", AccountType.ORG, persistUser("card-other-owner"));
        long otherDeveloper =
                Objects.requireNonNull(ensureAdminMembership(otherWorkspace).getAccountId());
        long otherItem = item(otherWorkspace.getId(), "scm.pull_request");
        var anotherWorkspaces = page(otherWorkspace.getId(), otherDeveloper, review(otherWorkspace.getId(), otherItem));

        long thread = item(workspace.getId(), "chat.thread");
        var slack = page(workspace.getId(), developerId, review(workspace.getId(), thread));
        long document = item(workspace.getId(), "docs.document");
        var outline = page(workspace.getId(), developerId, review(workspace.getId(), document));

        // The copy on the work itself is not an ID that the practice page shows.
        var onWork = FeedbackIds.onWork(workspace.getId(), reviewId, developerId);
        save(onWork, workspace.getId(), developerId, itemId, reviewId, FeedbackDestination.ON_WORK);

        // The person's own practice feedback of a team review, and in a state that the practice page does not show
        // (F7).
        var team = page(workspace.getId(), developerId, teamReview());
        var replaced = save(
                UUID.randomUUID(),
                workspace.getId(),
                developerId,
                null,
                reviewId,
                FeedbackDestination.PRACTICE_PAGE,
                FeedbackState.REPLACED);

        // Each ID gets the same answer from the card, its commands and a command on it.
        var requests = new ArrayList<WebTestClient.RequestHeadersSpec<?>>();
        for (UUID id :
                List.of(UUID.randomUUID(), anotherPersons, anotherWorkspaces, slack, outline, onWork, team, replaced)) {
            requests.add(request(id));
            requests.add(command(id, UUID.randomUUID()));
            requests.add(send(id, "WITHDRAW", null));
        }
        // The caller's own card has no such command and no such problem, and a card without a copy has no command.
        requests.add(command(own, UUID.randomUUID()));
        requests.add(
                command(page(workspace.getId(), developerId, review(workspace.getId(), itemId)), UUID.randomUUID()));
        requests.add(send(own, "EXCLUDE_PROBLEM", UUID.randomUUID()));
        var bodies = requests.stream().map(this::notFound).toList();
        assertThat(bodies).allSatisfy(body -> assertThat(body).isEqualTo(bodies.getFirst()));
        assertThat(bodies.getFirst().path("status").asInt()).isEqualTo(404);

        // The practice page's summary knows the same one card and no other. The person's practice page of the other
        // workspace knows only that workspace's card.
        var asked = List.of(own, anotherPersons, anotherWorkspaces, slack, outline, onWork, team, replaced);
        assertThat(cards.copies(workspace.getId(), developerId, asked, false).summaries())
                .containsOnlyKeys(own);
        assertThat(cards.copies(otherWorkspace.getId(), developerId, asked, false)
                        .summaries())
                .containsOnlyKeys(anotherWorkspaces);
    }

    private int status(UUID feedbackId) {
        return request(feedbackId)
                .exchange()
                .expectBody(Void.class)
                .returnResult()
                .getStatus()
                .value();
    }

    /** The 404 body without what belongs to the request alone: its path, which names the ID, and its request ID. */
    private JsonNode notFound(WebTestClient.RequestHeadersSpec<?> request) {
        String body = request.exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
        var problem = (ObjectNode) mapper.readTree(Objects.requireNonNull(body));
        problem.remove("instance");
        problem.remove("requestId");
        return problem;
    }

    private WebTestClient.RequestHeadersSpec<?> request(UUID feedbackId) {
        return client.get()
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/practices/feedback/" + feedbackId + "/card")
                .headers(TestAuthUtils.withCurrentUser());
    }

    private WebTestClient.RequestHeadersSpec<?> command(UUID feedbackId, UUID operationId) {
        return client.get()
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/practices/feedback/" + feedbackId
                        + "/card/commands/" + operationId)
                .headers(TestAuthUtils.withCurrentUser());
    }

    private WebTestClient.RequestHeadersSpec<?> send(UUID feedbackId, String command, @Nullable UUID problemId) {
        var body = new HashMap<String, Object>(
                Map.of("operationId", UUID.randomUUID(), "revision", "0".repeat(64), "command", command));
        if (problemId != null) body.put("problemId", problemId);
        return client.post()
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/practices/feedback/" + feedbackId
                        + "/card/commands")
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(body);
    }

    private long item(long workspaceId, String kind) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_id,created_at) VALUES (?,?,?,?) RETURNING id",
                Long.class,
                workspaceId,
                kind,
                Unique.id(),
                Timestamp.from(AT)));
    }

    private UUID review(long workspaceId, long item) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO"
                        + " review(id,workspace_id,item_id,kind,item_version,origin,status,ordered_at,created_at,version_kind,audience)"
                        + " VALUES (?,?,?,'ITEM','v1','REQUEST','RUNNING',?,?,'ITEM_REVISION','PERSONAL')",
                id,
                workspaceId,
                item,
                Timestamp.from(AT),
                Timestamp.from(AT));
        return id;
    }

    private UUID teamReview() {
        UUID team = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id,workspace_id,name,created_at) VALUES (?,?,'Cups',now())",
                team,
                workspace.getId());
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO review(id,workspace_id,item_id,kind,item_version,origin,status,ordered_at,created_at,"
                        + "version_kind,audience,audience_team_id)"
                        + " VALUES (?,?,?,'ITEM','v1','REQUEST','RUNNING',?,?,'SUBMITTED_VERSION','TEAM',?)",
                id,
                workspace.getId(),
                itemId,
                Timestamp.from(AT),
                Timestamp.from(AT),
                team);
        return id;
    }

    /** A practice-page feedback, which names no item in production: its review does. */
    private UUID page(long workspaceId, long developer, UUID review) {
        return save(UUID.randomUUID(), workspaceId, developer, null, review, FeedbackDestination.PRACTICE_PAGE);
    }

    private UUID save(
            UUID id,
            long workspaceId,
            long developer,
            @Nullable Long item,
            UUID review,
            FeedbackDestination destination) {
        return save(id, workspaceId, developer, item, review, destination, FeedbackState.DELIVERED);
    }

    private UUID save(
            UUID id,
            long workspaceId,
            long developer,
            @Nullable Long item,
            UUID review,
            FeedbackDestination destination,
            FeedbackState state) {
        feedback.saveAndFlush(Feedback.builder()
                .id(id)
                .workspaceId(workspaceId)
                .reviewId(review)
                .itemId(item)
                .developerId(developer)
                .destination(destination)
                .state(state)
                .body("Add a focused regression test.")
                .createdAt(AT)
                .deliveredAt(state == FeedbackState.DELIVERED ? AT : null)
                .build());
        return id;
    }
}
