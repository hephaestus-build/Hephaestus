package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Outcome;
import de.tum.cit.aet.hephaestus.reviews.history.mcp.AdminReviewTools;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.testconfig.RunCallFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** An admin's MCP client goes from a signal in {@code list_reviews} to the feedback and the answer of its person. */
class GetReviewFeedbackToolIntegrationTest extends AdminReviewTools {
    @MockitoBean
    SessionComments comments;

    @Test
    void shouldFollowADisagreementToTheFindingAndItsQuoteAndLoseAccessWithTheRepository() {
        var work = readableWork();
        var review = reviewed(work, Outcome.NOT_MET);
        long ws = review.getWorkspaceId();
        var call = RunCallFixtures.answered(ws, review.getId(), "judge");
        var shared = disputed(review, "This branch already handles the change.");
        // A comment after a personal review is not for staff.
        var hidden =
                disputed(data.answered(data.onOtherWork(work), now, ReviewAudience.PERSONAL), "PRIVATE_CONVERSATION");
        String filter = "\"signal\":\"DISPUTED\",\"practiceSlug\":\"%s\""
                .formatted(work.practice().key());
        var matches = check(LIST, "{" + filter + "}");
        var counts = check(LIST, "{" + filter + ",\"daily\":true}");
        assertThat(matches.path("reviews").size()).isOne();
        assertThat(counts.path("days").path(0).path("feedback").asLong()).isOne();
        var row = matches.path("reviews").path(0);
        assertThat(row.path("feedbackId").asString()).isEqualTo(shared.toString());
        String piece =
                "{\"feedbackId\":\"%s\"}".formatted(row.path("feedbackId").asString());
        var feedback = check(FEEDBACK, piece);
        assertThat(feedback.path("response").path("comment").asString())
                .isEqualTo("This branch already handles the change.");
        var concluded = feedback.path("finding");
        assertThat(concluded.path("statement").asString()).isEqualTo("A recorded problem");
        assertThat(concluded.path("checks").path(0).path("answer").asString()).isEqualTo("No");
        String ofReview = "{\"reviewId\":\"%s\"}".formatted(row.path("reviewId").asString());
        var answers = check(ANSWERS, ofReview);
        var finding = answers.path("findings").path(0);
        assertThat(finding.path("versionId").asString()).isEqualTo(shared.toString());
        assertThat(finding.path("evidence").path(0).path("quote").asString()).isEqualTo("A recorded problem");
        assertThat(List.of(matches, counts, feedback, answers).toString())
                .doesNotContain("PRIVATE_CONVERSATION", hidden.toString());
        assertRefused(FEEDBACK, "{\"feedbackId\":\"%s\"}".formatted(hidden));
        String step = "{\"reviewId\":\"%s\",\"callId\":\"%s\"}".formatted(review.getId(), call);
        assertThat(check(CALL, step).path("id").asString()).isEqualTo(call.toString());
        assertThat(check(COMPARISON, ofReview).path("workflows").isArray()).isTrue();

        jdbc.sql(
                        "UPDATE github.connected_repository SET repository_visibility_confirmed_at=NULL,public_observation_at=NULL WHERE workspace_id=:ws")
                .param("ws", ws)
                .update();
        assertRefused(FEEDBACK, piece);
        assertRefused(ANSWERS, ofReview);
        assertRefused(COMPARISON, ofReview);
        assertRefused(CALL, step);
        assertThat(check(LIST, ofReview).path("reviews")).isEmpty();
        assertThat(check(LIST, "{" + filter + "}").path("reviews")).isEmpty();
        assertThat(check(LIST, "{" + filter + ",\"daily\":true}").path("days")).isEmpty();
    }

    /** The access of the admin to the repository stays as it was. Only the repository leaves the workspace. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRefuseAnotherPersonsFeedbackWhenTheRepositoryLeaves(
            boolean byAdmin, @Autowired WorkspaceRepositoryMonitorService repositories) {
        var review = reviewed(readableWork(), Outcome.NOT_MET);
        long ws = review.getWorkspaceId();
        var shared = disputed(review, "This branch already handles the change.");
        String piece = "{\"feedbackId\":\"%s\"}".formatted(shared);
        String ofReview = "{\"reviewId\":\"%s\"}".formatted(review.getId());
        assertThat(check(FEEDBACK, piece).toString()).contains("A recorded problem");
        assertThat(check(ANSWERS, ofReview).toString()).contains("A recorded problem");
        assertThat(check(LIST, ofReview).path("reviews")).isNotEmpty();
        var connected = jdbc.sql("SELECT connection_id, server_id, native_id, name_with_owner"
                        + " FROM github.connected_repository WHERE workspace_id = :ws")
                .param("ws", ws)
                .query()
                .singleRow();
        long connection = (Long) connected.get("connection_id");

        var monitoring = fixtureSql.asWorkspaceCaller(repositories);
        if (byAdmin)
            monitoring.removeRepositoryFromMonitor(
                    local.workspace().getWorkspaceSlug(), connection, (String) connected.get("name_with_owner"));
        else
            monitoring.removeDeletedRepository(
                    ws, connection, (Long) connected.get("server_id"), (Long) connected.get("native_id"));

        assertRefused(FEEDBACK, piece);
        assertRefused(ANSWERS, ofReview);
        assertRefused(COMPARISON, ofReview);
        assertThat(check(LIST, ofReview).path("reviews")).isEmpty();
    }

    @Test
    void shouldRestartALargeFeedbackReadWhenTheAnswerChanges() {
        var review = reviewed(readableWork(), Outcome.NOT_MET);
        var shared = answered(review, "a".repeat(20000));
        var request = "{\"feedbackId\":\"%s\"}".formatted(shared);
        var cursor = check(FEEDBACK, request).path("nextCursor").asString();
        var next = "{\"feedbackId\":\"%s\",\"cursor\":\"%s\"}".formatted(shared, cursor);
        assertThat(check(FEEDBACK, next).path("json").asString()).isNotEmpty();

        answer(review, shared, "The guard covers only the first branch.", now.plusSeconds(1));
        assertRefused(FEEDBACK, next);
        assertThat(check(FEEDBACK, request).path("nextCursor").asString()).isNotEqualTo(cursor);
    }

    /** No AI stops reviews and answers by AI. It hides no words from a person who may read the work. */
    @Test
    void shouldGiveTheSameAnswerAfterThePersonChoosesNoAi() {
        var review = reviewed(readableWork(), Outcome.NOT_MET);
        var shared = disputed(review, "This guard is already present.");
        var request = "{\"feedbackId\":\"%s\"}".formatted(shared);
        var before = check(FEEDBACK, request).path("response");
        assertThat(before.path("comment").asString()).isEqualTo("This guard is already present.");

        jdbc.sql("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=:person")
                .param("person", person(review))
                .update();

        assertThat(check(FEEDBACK, request).path("response")).isEqualTo(before);
        assertThat(check(LIST, "{\"signal\":\"DISPUTED\"}").path("reviews")).hasSize(1);
        assertThat(check(LIST, "{\"daily\":true,\"signal\":\"DISPUTED\"}").path("days"))
                .hasSize(1);
    }

    @Test
    void shouldKeepClearedAndForeignAnswersOutOfDetailsListsAndCounts() {
        var review = reviewed(readableWork(), Outcome.NOT_MET);
        var shared = answered(review, "OLDER");
        String request = "{\"feedbackId\":\"%s\"}".formatted(shared);
        assertThat(check(FEEDBACK, request).path("response").path("comment").asString())
                .isEqualTo("OLDER");
        assertThat(check(LIST, "{\"signal\":\"ANSWERED\"}").path("reviews").values())
                .extracting(row -> row.path("feedbackId").asString())
                .containsExactly(shared.toString());

        answer(review, shared, null, now.plusSeconds(1));
        var foreign = data.answered(data.inAnotherWorkspace(local), now, ReviewAudience.OPERATIONAL);
        var other = answered(foreign, "FOREIGN");
        assertRefused(ANSWERS, "{\"reviewId\":\"%s\"}".formatted(foreign.getId()));
        assertRefused(FEEDBACK, "{\"feedbackId\":\"%s\"}".formatted(other));
        var detail = check(FEEDBACK, request);
        assertThat(detail.path("response").isNull()).isTrue();
        assertThat(detail.toString()).doesNotContain("OLDER");
        for (String signal : List.of("UNHELPFUL", "ANSWERED", "NOT_APPLICABLE")) {
            assertThat(check(LIST, "{\"signal\":\"%s\"}".formatted(signal)).path("reviews"))
                    .isEmpty();
            assertThat(check(LIST, "{\"daily\":true,\"signal\":\"%s\"}".formatted(signal))
                            .path("days"))
                    .isEmpty();
        }
        assertRefused(LIST, "{\"daily\":true,\"personId\":\"1\"}");
    }

    private static long person(Review review) {
        return Objects.requireNonNull(review.getRequestedById());
    }

    /** A comment on the work whose text the tool still shows. */
    private UUID commented(Review review) {
        var id = data.commentAt(review, now);
        when(comments.delivered(review.getWorkspaceId(), review.getItemId()))
                .thenReturn(List.of(LiveComment.of(review, person(review), "Check this branch.")));
        return id;
    }

    private UUID disputed(Review review, String words) {
        var id = commented(review);
        data.disputeFinding(review.getWorkspaceId(), id, person(review), words, now);
        return id;
    }

    private UUID answered(Review review, String words) {
        var id = commented(review);
        answer(review, id, words, now);
        return id;
    }

    /** @param words null when the person cleared the answer */
    private void answer(Review review, UUID feedback, @Nullable String words, Instant at) {
        long ws = review.getWorkspaceId();
        WorkFixtures.inWorkspace(
                ws,
                () -> jdbc.sql("""
                INSERT INTO feedback_response(id,workspace_id,account_id,finding_version_id,resolution,usefulness,comment,created_at)
                VALUES (gen_random_uuid(),:ws,:person,:feedback,:resolution,:usefulness,:words,:at)
                """)
                        .param("ws", ws)
                        .param("person", person(review))
                        .param("feedback", feedback)
                        .param("resolution", words == null ? null : "NOT_APPLICABLE")
                        .param("usefulness", words == null ? null : "UNHELPFUL")
                        .param("words", words)
                        .param("at", Timestamp.from(at))
                        .update());
    }
}
