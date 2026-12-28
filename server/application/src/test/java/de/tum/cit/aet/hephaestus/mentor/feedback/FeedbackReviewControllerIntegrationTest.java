package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.mentor.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckFacts;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackChecks;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackUsefulness;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;

class FeedbackReviewControllerIntegrationTest extends AbstractFeedbackIntegrationTest {
    /** A read of the developer's conversation; a column such as {@code conversation_entry_id} is not one. */
    private static final Pattern CONVERSATION_TABLE =
            Pattern.compile("\\bconversation(_entry|_turn)?\\b", Pattern.CASE_INSENSITIVE);

    /** The location value, which names no table. Only this literal is removed, so no identifier can hide. */
    private static final String LOCATION_LITERAL = "'CONVERSATION'";

    @Autowired
    WebTestClient client;

    @Autowired
    SqlRequestTrace requests;

    @Autowired
    JdbcClient jdbcClient;

    @Autowired
    Clock clock;

    String route() {
        return "/workspaces/" + workspace.getWorkspaceSlug() + "/practices/reviews/feedback";
    }

    @Test
    @WithAdminUser
    void shouldExposeExactCopyUncertaintyAndRequiredNullableDetailFields() {
        var parent = piece(FeedbackDestination.ON_WORK, FeedbackState.UNCONFIRMED, null);
        summary(parent, FeedbackCopyState.WRITE_STARTED);
        client.get()
                .uri(route() + "/" + parent.getId())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.state")
                .isEqualTo("UNCONFIRMED")
                .jsonPath("$.copyCounts.writeStarted")
                .isEqualTo(1)
                .jsonPath("$.copies[0].writeStartedAt")
                .exists()
                .jsonPath("$.copies[0].externalRef")
                .isEmpty()
                .jsonPath("$.copies[0].conversationEntryId")
                .doesNotHaveJsonPath()
                .jsonPath("$.textHidden")
                .isEqualTo(true)
                .jsonPath("$.body")
                .isEmpty()
                .jsonPath("$.answer")
                .doesNotExist()
                .jsonPath("$.basis")
                .isArray();
    }

    /**
     * The detail shows each edge of an operational basis in its order, so a result that two edges name shows twice. It
     * shows no edge while the review is personal.
     */
    @Test
    @WithAdminUser
    void shouldShowEachEdgeOfTheBasisInItsOrderWithARepeatedResult() {
        var parent = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        summary(parent, FeedbackCopyState.POSTED);
        var repeated = negativeResult();
        var other = result();
        var problem = problems.findByWorkspaceIdAndResultIdOrderByPositionAsc(workspace.getId(), repeated.getId())
                .getFirst()
                .getId();
        edge(parent, repeated.getId(), null, 0);
        edge(parent, other.getId(), null, 1);
        edge(parent, repeated.getId(), problem, 2);
        detail(parent)
                .jsonPath("$.resultCount")
                .isEqualTo(0)
                .jsonPath("$.basis")
                .isEmpty();
        new TeamReviewRows(jdbcClient).audience(reviewId, ReviewAudience.OPERATIONAL, null);
        var order = List.of(
                repeated.getId().toString(),
                other.getId().toString(),
                repeated.getId().toString());

        detail(parent)
                .jsonPath("$.resultCount")
                .isEqualTo(2)
                .jsonPath("$.basis[*].resultId")
                .value(ids -> assertThat(ids)
                        .asInstanceOf(InstanceOfAssertFactories.LIST)
                        .containsExactlyElementsOf(order))
                .jsonPath("$.basis[*].result.id")
                .value(ids -> assertThat(ids)
                        .asInstanceOf(InstanceOfAssertFactories.LIST)
                        .containsExactlyElementsOf(order))
                .jsonPath("$.basis[*].ordinal")
                .value(ordinals -> assertThat(ordinals)
                        .asInstanceOf(InstanceOfAssertFactories.LIST)
                        .containsExactly(0, 1, 2))
                .jsonPath("$.basis[0].problemId")
                .isEmpty()
                .jsonPath("$.basis[2].problemId")
                .isEqualTo(problem.toString());
    }

    /**
     * The checks of a review outside the reader's teams read as those of a review that does not exist (404). When the
     * reader joins the team, the checks of a review whose submitted version is not available read as gone (410).
     */
    @Test
    @WithAdminUser
    void shouldReadTheChecksOfAnUnreadableReviewAsUnknownAndOfAnEndedVersionAsGone() {
        result();
        var rows = new TeamReviewRows(jdbcClient);
        rows.teamMentoring(workspace.getId(), true);
        var team = rows.team(workspace.getId(), anotherMember("team-member"));
        // The reviewed item is no team work, so the review names no available submitted version.
        rows.audience(reviewId, "SUBMITTED_VERSION", ReviewAudience.TEAM, team);

        var unknown = checksNotFound(UUID.randomUUID());
        assertThat(checksNotFound(reviewId))
                .usingRecursiveComparison()
                // The instance is the request path, which holds the review id; each request has its own id.
                .ignoringFields("instance", "properties.requestId")
                .isEqualTo(unknown);

        rows.join(workspace.getId(), team, developerId);
        client.get()
                .uri(checks(reviewId))
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.GONE)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("Evidence no longer available");
    }

    /** The upgrade marks feedback that an admin approved with an entry that has no check, because no check ran. */
    @Test
    @WithAdminUser
    void shouldShowNoCheckForAStoredApprovalThatHasNone() {
        var parent = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        summary(parent, FeedbackCopyState.POSTED);
        var composed = new FeedbackCheck(
                FeedbackCheckStage.COMPOSITION,
                true,
                null,
                AT,
                new FeedbackCheckFacts(0, 0, true, true, true, true, false, true, true, false));
        parent.setChecks(Map.of(FeedbackCheckStage.COMPOSITION, new FeedbackChecks(List.of(composed), AT)));
        feedback.saveAndFlush(parent);
        jdbcClient
                .sql("UPDATE feedback SET checks = checks ||"
                        + " '{\"APPROVED\":{\"checks\":[],\"evaluatedAt\":\"2026-10-01T00:01:00.000000Z\"}}'::jsonb"
                        + " WHERE id = ?")
                .param(parent.getId())
                .update();

        assertThat(feedback.findById(parent.getId()).orElseThrow().getChecks())
                .containsOnlyKeys(FeedbackCheckStage.COMPOSITION, FeedbackCheckStage.APPROVED)
                .containsEntry(
                        FeedbackCheckStage.APPROVED,
                        new FeedbackChecks(List.of(), Instant.parse("2026-10-01T00:01:00Z")));
        detail(parent).jsonPath("$.checks[*].stage").isEqualTo("COMPOSITION");
        client.get()
                .uri(checks(reviewId))
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[*].stage")
                .isEqualTo("COMPOSITION");
    }

    private String checks(UUID review) {
        return "/workspaces/" + workspace.getWorkspaceSlug() + "/practices/reviews/" + review + "/feedback-checks";
    }

    private ProblemDetail checksNotFound(UUID review) {
        return Objects.requireNonNull(client.get()
                .uri(checks(review))
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody());
    }

    private void edge(Feedback parent, UUID result, @Nullable UUID problem, int ordinal) {
        basis.saveAndFlush(TextSource.builder()
                .id(FeedbackIds.basis(parent.getId(), result, problem))
                .workspaceId(workspace.getId())
                .feedbackId(parent.getId())
                .resultId(result)
                .problemId(problem)
                .developerId(developerId)
                .ordinal(ordinal)
                .build());
    }

    @Test
    @WithAdminUser
    void shouldRefuseAPageWhoseOffsetNoListCanReach() {
        client.get()
                .uri(route() + "?page=30000000&size=100")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("This page is past the end of the list. Ask for a lower page.");
    }

    /** ADR 0125 decision 1: a staff feedback read says nothing of the developer's answer, whatever that answer is. */
    @Test
    @WithAdminUser
    void shouldSayNothingOfADevelopersAnswerOnFeedbackThatNamesThem() {
        var disagreed = answered(FeedbackResolution.DISAGREE, FeedbackUsefulness.UNHELPFUL, "The rule allows this.");
        var notApplicable = answered(FeedbackResolution.NOT_APPLICABLE, null, "This file is generated.");
        var unanswered = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);

        for (var parent : List.of(disagreed, notApplicable, unanswered)) {
            detail(parent)
                    .jsonPath("$.person")
                    .exists()
                    .jsonPath("$.answer")
                    .doesNotExist()
                    .jsonPath("$.disagreedAt")
                    .doesNotExist();
        }
        // The removed filter changes nothing, so it selects nobody.
        for (String query : List.of("?disagreed=true", "?disagreed=false", "")) {
            client.get()
                    .uri(route() + query)
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.totalElements")
                    .isEqualTo(3)
                    .jsonPath("$.content[0].disagreedAt")
                    .doesNotExist();
        }
    }

    /** A developer's answer holds later feedback back, so its reason reads as one with reasons that need no answer. */
    @Test
    @WithAdminUser
    void shouldReadAHeldBackReasonTheSameWhetherOrNotTheDeveloperAnswered() {
        var disagreed = withheld(FeedbackStopReason.REACTED_DISAGREE);
        var notApplicable = withheld(FeedbackStopReason.REACTED_NOT_APPLICABLE);
        var composer = withheld(FeedbackStopReason.COMPOSER_WITHHELD);
        var capped = withheld(FeedbackStopReason.VOLUME_CAPPED);

        for (var parent : List.of(disagreed, notApplicable, composer)) {
            detail(parent)
                    .jsonPath("$.stopReason")
                    .isEqualTo("NOT_SENT_AGAIN")
                    .jsonPath("$.checks.length()")
                    .isEqualTo(0);
        }
        detail(capped)
                .jsonPath("$.stopReason")
                .isEqualTo("VOLUME_CAPPED")
                .jsonPath("$.checks[0].reason")
                .isEqualTo("VOLUME_CAPPED");
        selects("?stopReason=NOT_SENT_AGAIN", 3);
        selects("?stopReason=REACTED_DISAGREE", 0);
        selects("?stopReason=REACTED_NOT_APPLICABLE", 0);
        selects("?stopReason=VOLUME_CAPPED", 1);
        client.get()
                .uri(route() + "/reasons")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.length()")
                .isEqualTo(2)
                .jsonPath("$[0].reason")
                .isEqualTo("NOT_SENT_AGAIN")
                .jsonPath("$[0].count")
                .isEqualTo(3)
                .jsonPath("$[1].reason")
                .isEqualTo("VOLUME_CAPPED");
    }

    /**
     * ADR 0125 decision 1: what a person set for themselves is private. The same feedback, with only its stored reason
     * changed, gives staff the same bytes on every route, and a filter by the stored reason finds nothing.
     */
    @Test
    @WithAdminUser
    void shouldGiveStaffTheSameAnswersWhicheverPrivateReasonHeldFeedbackBack() {
        var held = withheld(FeedbackStopReason.COMPOSER_WITHHELD);
        var sent = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        var copy = summary(sent, FeedbackCopyState.WITHHELD, FeedbackStopReason.COMPOSER_WITHHELD);
        var expected = staffAnswers(held, sent);
        assertThat(expected.get("/reasons")).contains("NOT_SENT_AGAIN").doesNotContain("COMPOSER_WITHHELD");

        for (var reason : StaffStopReasons.NOT_SENT_AGAIN) {
            jdbc.update(
                    "UPDATE feedback SET stop_reason = ?, checks = ?::jsonb WHERE id = ?",
                    reason.name(),
                    mapper.writeValueAsString(Map.of(FeedbackCheckStage.AUTOMATIC, refusal(reason))),
                    held.getId());
            jdbc.update(
                    "UPDATE feedback SET checks = ?::jsonb WHERE id = ?",
                    mapper.writeValueAsString(Map.of(FeedbackCheckStage.AUTOMATIC, refusal(reason))),
                    sent.getId());
            jdbc.update(
                    "UPDATE feedback_copy SET stop_reason = ? WHERE workspace_id = ? AND id = ?",
                    reason.name(),
                    sent.getWorkspaceId(),
                    copy.getId());
            jdbc.update(
                    "UPDATE comment_placement SET last_error = ? WHERE workspace_id = ? AND copy_id = ?",
                    reason.name(),
                    sent.getWorkspaceId(),
                    copy.getId());

            assertThat(staffAnswers(held, sent)).as(reason.name()).isEqualTo(expected);
            selects("?stopReason=" + reason.name(), 0);
        }
    }

    /**
     * Staff see whether the comment is on the work. The request to remove it, its send and how the provider answered are
     * the developer's answer, so they change no byte on any route.
     */
    @ParameterizedTest
    @EnumSource(
            value = FeedbackCopyState.class,
            names = {"WRITE_STARTED", "POSTED", "RETRACTED"})
    @WithAdminUser
    void shouldGiveStaffTheSameAnswersWhetherOrNotTheDeveloperAskedToRemoveTheComment(FeedbackCopyState state) {
        var sent = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        var copy = summary(sent, state);
        endedSend(sent);
        var expected = staffAnswers(sent);

        askedToRemove(sent, copy, state);

        assertThat(staffAnswers(sent)).isEqualTo(expected);
    }

    /** Staff withdrew the feedback before, so they follow how the correction goes and can try it again. */
    @Test
    @WithAdminUser
    void shouldStillShowStaffHowTheirOwnWithdrawalGoesWhenTheDeveloperAskedToRemoveTheComment() {
        var sent = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        var copy = summary(sent, FeedbackCopyState.POSTED);
        withdrawByStaff(sent);
        endedSend(sent);
        askedToRemove(sent, copy, FeedbackCopyState.POSTED);

        detail(sent)
                .jsonPath("$.sends[0].action")
                .isEqualTo("RETRACT")
                .jsonPath("$.sends[0].state")
                .isEqualTo("PENDING")
                .jsonPath("$.copies[0].readback")
                .isEqualTo("TRANSIENT")
                .jsonPath("$.copies[0].stopReason")
                .isEqualTo("WRITTEN_BY_ANOTHER_ACCOUNT");
    }

    /** The open send of the removal serves the withdrawal too. Its own times would say when the developer asked. */
    @Test
    @WithAdminUser
    void shouldShowStaffTheOpenSendOfARemovalOnlyFromTheirWithdrawalOn() {
        var sent = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        askedToRemove(sent, summary(sent, FeedbackCopyState.POSTED), FeedbackCopyState.POSTED);
        withdrawByStaff(sent);
        var decided = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT decided_at FROM feedback_decision WHERE feedback_id = ?", Timestamp.class, sent.getId()));

        var send = mapper.readTree(body(route() + "/" + sent.getId()))
                .path("sends")
                .path(0);

        assertThat(send.path("state").asString()).isEqualTo("PENDING");
        for (String time : List.of("createdAt", "updatedAt", "nextAttemptAt"))
            assertThat(Instant.parse(send.path(time).asString())).as(time).isEqualTo(decided.toInstant());
    }

    private void withdrawByStaff(Feedback sent) {
        jdbc.update(
                "INSERT INTO feedback_decision(id,workspace_id,feedback_id,action,actor_account_id,note,decided_at)"
                        + " VALUES (?,?,?,'WITHDRAW',?,'Withdraw the wrong feedback',clock_timestamp())",
                UUID.randomUUID(),
                workspace.getId(),
                sent.getId(),
                developerId);
    }

    private void endedSend(Feedback sent) {
        sendQueue.queue(sent, FeedbackSendAction.POST, FeedbackSendState.PENDING);
        jdbc.update(
                "UPDATE agent_action SET state = 'CANCELLED', stop_reason = 'WITHDRAWN', payload = NULL,"
                        + " ended_at = clock_timestamp(), updated_at = clock_timestamp() WHERE workspace_id = ?",
                workspace.getId());
    }

    private void askedToRemove(Feedback sent, FeedbackCopy copy, FeedbackCopyState state) {
        // A removal records how it went only on a copy that reached the work.
        jdbc.update("UPDATE feedback_copy SET removal_asked_at=clock_timestamp() WHERE id=?", copy.getId());
        if (state != FeedbackCopyState.WRITE_STARTED) {
            PostgreSQLTestContainer.ownerJdbc()
                    .update(
                            "UPDATE comment_placement SET wanted='GONE',last_error='refused',"
                                    + "stop_reason='WRITTEN_BY_ANOTHER_ACCOUNT',readback='TRANSIENT' WHERE copy_id=?",
                            copy.getId());
        }
        sendQueue.queue(
                sent,
                state == FeedbackCopyState.WRITE_STARTED ? FeedbackSendAction.POST : FeedbackSendAction.RETRACT,
                FeedbackSendState.PENDING);
    }

    private Map<String, String> staffAnswers(Feedback... pieces) {
        var answers = new TreeMap<String, String>();
        for (String path : List.of("", "?stopReason=NOT_SENT_AGAIN", "/reasons", "/locations"))
            answers.put(path, body(route() + path));
        for (var piece : pieces) {
            answers.put("/" + piece.getId(), body(route() + "/" + piece.getId()));
            answers.put("/" + piece.getId() + "/decisions", body(route() + "/" + piece.getId() + "/decisions"));
        }
        answers.put(
                "/feedback-checks",
                body("/workspaces/" + workspace.getWorkspaceSlug() + "/practices/reviews/" + reviewId
                        + "/feedback-checks"));
        return answers;
    }

    private String body(String uri) {
        return Objects.requireNonNull(client.get()
                .uri(uri)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }

    /** A note withheld for a private reason must leave no trace beside posted notes. */
    @Test
    @WithAdminUser
    void shouldShowNoNoteThatAnAnswerHeldBackWhileItsFeedbackWentOn() {
        for (var reason : List.of(FeedbackStopReason.REACTED_DISAGREE, FeedbackStopReason.REACTED_NOT_APPLICABLE)) {
            var live = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
            summary(live, FeedbackCopyState.WITHHELD, reason);
            detail(live)
                    .jsonPath("$.copies.length()")
                    .isEqualTo(0)
                    .jsonPath("$.copyCounts.withheld")
                    .isEqualTo(0);
        }

        var capped = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        summary(capped, FeedbackCopyState.WITHHELD, FeedbackStopReason.VOLUME_CAPPED);
        detail(capped)
                .jsonPath("$.copies[0].stopReason")
                .isEqualTo("VOLUME_CAPPED")
                .jsonPath("$.copyCounts.withheld")
                .isEqualTo(1);

        // Feedback that an answer held back as a whole reads as the composer's own withholding: its reason, and no
        // text and no copy, which the composer's has none of either.
        for (var reason : List.of(FeedbackStopReason.REACTED_DISAGREE, FeedbackStopReason.REACTED_NOT_APPLICABLE)) {
            var whole = withheld(reason);
            summary(whole, FeedbackCopyState.WITHHELD, reason);
            sameAsTheComposersWithholding(whole);
        }
        sameAsTheComposersWithholding(composerWithheld());
    }

    private void sameAsTheComposersWithholding(Feedback parent) {
        detail(parent)
                .jsonPath("$.stopReason")
                .isEqualTo("NOT_SENT_AGAIN")
                .jsonPath("$.body")
                .isEmpty()
                .jsonPath("$.bodyPreview")
                .isEmpty()
                .jsonPath("$.textHidden")
                .isEqualTo(false)
                .jsonPath("$.copies.length()")
                .isEqualTo(0)
                .jsonPath("$.copyCounts.withheld")
                .isEqualTo(0);
    }

    @Test
    @WithAdminUser
    void shouldExposePrivateFeedbackOnlyAsCountsAboveTheThreshold() {
        var privatePiece = privatePiece(developerId, FeedbackState.DELIVERED);
        for (int copy = 0; copy < 4; copy++) {
            privatePiece(developerId, FeedbackState.DELIVERED);
        }
        var failed = piece(FeedbackDestination.ON_WORK, FeedbackState.FAILED, null);
        var uncertain = piece(FeedbackDestination.ON_WORK, FeedbackState.UNCONFIRMED, null);
        summary(failed, FeedbackCopyState.FAILED);
        summary(uncertain, FeedbackCopyState.WRITE_STARTED);

        client.get()
                .uri(route() + "/" + privatePiece.getId())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        client.get()
                .uri(route() + "/delivery-summary")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.current.stages[0].pieces")
                .doesNotExist()
                .jsonPath("$.current.stages[1].pieces")
                .doesNotExist()
                .jsonPath("$.openFailures[*].count")
                .value(counts -> assertThat(counts)
                        .asInstanceOf(InstanceOfAssertFactories.LIST)
                        .containsExactly(1, 1));
        client.get()
                .uri(route() + "/comments?failed=true&size=10")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[*].feedbackId")
                .value(ids -> assertThat(ids)
                        .asInstanceOf(InstanceOfAssertFactories.LIST)
                        .containsExactlyInAnyOrder(
                                failed.getId().toString(), uncertain.getId().toString()));
        for (var entry : Map.of("FAILED", failed, "UNCONFIRMED", uncertain).entrySet()) {
            client.get()
                    .uri(route() + "/comments?reason=OTHER_WORK/" + entry.getKey() + "&size=1")
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.totalElements")
                    .isEqualTo(1)
                    .jsonPath("$.content[0].feedbackId")
                    .isEqualTo(entry.getValue().getId().toString());
        }
        client.get()
                .uri(route() + "/comments?reason=GITHUB/FAILED")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(0);
    }

    /** As `CompositionPackages` stores a quiet review on the work: no summary, no note, so no text and no copy. */
    private Feedback composerWithheld() {
        return feedback.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .reviewId(reviewId)
                .itemKind("scm.pull_request")
                .itemId(itemId)
                .developerId(developerId)
                .destination(FeedbackDestination.ON_WORK)
                .state(FeedbackState.WITHHELD)
                .stopReason(FeedbackStopReason.COMPOSER_WITHHELD)
                .checks(Map.of(FeedbackCheckStage.AUTOMATIC, refusal(FeedbackStopReason.COMPOSER_WITHHELD)))
                .createdAt(Instant.parse("2026-10-14T12:00:00Z"))
                .build());
    }

    private Feedback withheld(FeedbackStopReason reason) {
        return feedback.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .reviewId(reviewId)
                .itemKind("scm.pull_request")
                .itemId(itemId)
                .developerId(developerId)
                .destination(FeedbackDestination.ON_WORK)
                .state(FeedbackState.WITHHELD)
                .stopReason(reason)
                .checks(Map.of(FeedbackCheckStage.AUTOMATIC, refusal(reason)))
                .body("Add a focused regression test.")
                .createdAt(Instant.parse("2026-10-14T12:00:00Z"))
                .build());
    }

    private static FeedbackChecks refusal(FeedbackStopReason reason) {
        var facts = new FeedbackCheckFacts(0, 0, true, true, true, true, false, true, true, false);
        return new FeedbackChecks(
                List.of(new FeedbackCheck(FeedbackCheckStage.AUTOMATIC, false, reason, AT, facts)), AT);
    }

    private void selects(String query, int total) {
        client.get()
                .uri(route() + query)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(total);
    }

    private Feedback answered(
            @Nullable FeedbackResolution resolution, @Nullable FeedbackUsefulness usefulness, String comment) {
        return answered(resolution, usefulness, comment, AT);
    }

    private Feedback answered(
            @Nullable FeedbackResolution resolution,
            @Nullable FeedbackUsefulness usefulness,
            String comment,
            Instant at) {
        var parent = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        respond(parent, resolution, usefulness, comment, at);
        return parent;
    }

    private void respond(
            Feedback parent,
            @Nullable FeedbackResolution resolution,
            @Nullable FeedbackUsefulness usefulness,
            @Nullable String comment,
            Instant at) {
        responses.saveAndFlush(FeedbackResponse.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .feedbackId(parent.getId())
                .resolution(resolution)
                .usefulness(usefulness)
                .comment(comment)
                .createdAt(at)
                .build());
    }

    private WebTestClient.BodyContentSpec detail(Feedback parent) {
        return client.get()
                .uri(route() + "/" + parent.getId())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody();
    }

    @Test
    @WithAdminUser
    void shouldCountPrivateFeedbackAcrossAGroupOfRecipients() {
        for (int member = 0; member < 10; member++) {
            var accountId = anotherMember("Learner " + member);
            privatePiece(accountId, member < 5 ? FeedbackState.DELIVERED : FeedbackState.WITHHELD);
        }

        client.get()
                .uri(route() + "/delivery-summary")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.current.stages[0].pieces")
                .isEqualTo(10)
                .jsonPath("$.current.stages[1].pieces")
                .isEqualTo(5)
                .jsonPath("$.current.stages[2].pieces")
                .isEqualTo(5)
                .jsonPath("$.previous.stages")
                .isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldWithholdCountsWhenTheSamePeopleReceiveAndMissFeedback() {
        for (int member = 0; member < 5; member++) {
            var accountId = anotherMember("Learner " + member);
            privatePiece(accountId, FeedbackState.DELIVERED);
            privatePiece(accountId, FeedbackState.WITHHELD);
        }

        client.get()
                .uri(route() + "/delivery-summary")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.current.stages[0].pieces")
                .isEqualTo(10)
                .jsonPath("$.current.stages[1].pieces")
                .doesNotExist()
                .jsonPath("$.current.stages[2].pieces")
                .doesNotExist();
    }

    private Feedback privatePiece(long accountId, FeedbackState state) {
        var lastWeek = clock.instant()
                .atOffset(ZoneOffset.UTC)
                .truncatedTo(ChronoUnit.DAYS)
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                .minusDays(1)
                .toInstant();
        return feedback.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .reviewId(reviewId)
                .itemKind(itemKind)
                .itemId(itemId)
                .developerId(accountId)
                .destination(FeedbackDestination.PRACTICE_PAGE)
                .state(state)
                .body(state == FeedbackState.DELIVERED ? "Add a focused regression test." : null)
                .stopReason(state == FeedbackState.WITHHELD ? FeedbackStopReason.COMPOSER_WITHHELD : null)
                .createdAt(lastWeek)
                .deliveredAt(state == FeedbackState.DELIVERED ? lastWeek : null)
                .build());
    }

    @Test
    @WithAdminUser
    void shouldUseTheSameStateAndDatePredicatesForPagesAndCounts() {
        var selected = piece(FeedbackDestination.ON_WORK, FeedbackState.READY, null);
        piece(FeedbackDestination.ON_WORK, FeedbackState.FAILED, null);
        client.get()
                .uri(route() + "?state=READY&from=2026-10-14T00:00:00Z&to=2026-10-15T00:00:00Z")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1)
                .jsonPath("$.content[0].id")
                .isEqualTo(selected.getId().toString());
        client.get()
                .uri(route() + "/locations?state=READY&from=2026-10-14T00:00:00Z&to=2026-10-15T00:00:00Z")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[0].reason")
                .isEqualTo("OTHER_WORK")
                .jsonPath("$[0].count")
                .isEqualTo(1);
    }

    @Test
    @WithAdminUser
    void shouldHideAnotherWorkspacesFeedbackEvenFromAnInstanceAdministrator() {
        var parent = piece(FeedbackDestination.ON_WORK, FeedbackState.UNCONFIRMED, null);
        var other = createWorkspace(
                "feedback-other", "Other workspace", "other-org", AccountType.ORG, persistUser("other-owner"));
        ensureAdminMembership(other);
        client.get()
                .uri("/workspaces/" + other.getWorkspaceSlug() + "/practices/reviews/feedback/delivery-summary")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.openFailures")
                .isEmpty();
        client.get()
                .uri("/workspaces/" + other.getWorkspaceSlug() + "/practices/reviews/feedback/" + parent.getId())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        client.get()
                .uri("/workspaces/" + other.getWorkspaceSlug() + "/practices/reviews/" + reviewId + "/feedback-checks")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        client.post()
                .uri("/workspaces/" + other.getWorkspaceSlug() + "/practices/reviews/feedback/" + parent.getId()
                        + "/retry")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(sends.findById(parent.getId())).isEmpty();
    }

    @Test
    @WithMentorUser
    void shouldRequireWorkspaceAdministrationForFeedbackAndDecisions() {
        ensureMembership(workspace, persistUser("mentor"), Membership.WorkspaceRole.MEMBER);
        var parent = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        client.get()
                .uri(route() + "/delivery-summary")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        client.get()
                .uri(route())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        client.get()
                .uri(route() + "/" + parent.getId() + "/decisions")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        client.post()
                .uri(route() + "/" + parent.getId() + "/retry")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        assertThat(sends.findById(parent.getId())).isEmpty();
        assertThat(decisions.findByWorkspaceIdAndFeedbackIdOrderByDecidedAtDescIdDesc(
                        workspace.getId(), parent.getId()))
                .isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldRejectRetiredOrUnknownStatesAndInvalidPageBounds() {
        client.get()
                .uri(route() + "?state=PREPARED")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        client.get()
                .uri(route() + "?size=101")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    /** A delivery in the app or in Slack must leave the entire staff response unchanged (ADR 0125). */
    @Test
    @WithAdminUser
    void shouldKeepConversationDeliveryOutOfStaffReadsAndActions() {
        long developer =
                Objects.requireNonNull(persistAccount("Conversation developer").getId());
        workspaceMembershipService.createMembership(workspace, developer, Membership.WorkspaceRole.MEMBER);
        var before = staffAnswers();
        var inApp = piece(FeedbackDestination.CONVERSATION, FeedbackState.DELIVERED, AT);
        var inSlack = piece(FeedbackDestination.CONVERSATION, FeedbackState.DELIVERED, AT);
        var waiting = piece(FeedbackDestination.CONVERSATION, FeedbackState.READY, null);
        for (var piece : List.of(inApp, inSlack, waiting)) {
            jdbc.update("UPDATE feedback SET person_account_id = ? WHERE id = ?", developer, piece.getId());
        }
        UUID conversation = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO conversation(id,workspace_id,account_id,created_at,last_activity_at)"
                        + " VALUES (?,?,?,?,?)",
                conversation,
                workspace.getId(),
                developer,
                Timestamp.from(AT),
                Timestamp.from(AT));
        assertThat(staffAnswers()).as("before any chat copy is posted").isEqualTo(before);
        shownIn(inApp, conversation, 1, "APP");
        shownIn(inSlack, conversation, 2, "SLACK");

        assertThat(staffAnswers())
                .as("after the app and Slack copies are posted")
                .isEqualTo(before);
        selects("?developerId=" + developer + "&location=CONVERSATION&state=DELIVERED", 0);
        selects("?destination=CONVERSATION", 0);
        readsNoConversation(
                "the filtered page and its count",
                requests.measure(
                                client,
                                http -> http.get()
                                        .uri(route() + "?location=CONVERSATION&size=1")
                                        .headers(TestAuthUtils.withCurrentUser())
                                        .exchange()
                                        .expectStatus()
                                        .isOk()
                                        .expectBody()
                                        .jsonPath("$.totalElements")
                                        .isEqualTo(0)
                                        .jsonPath("$.content")
                                        .isEmpty())
                        .sql());
        readsNoConversation(
                "the location counts",
                requests.measure(
                                client,
                                http -> http.get()
                                        .uri(route() + "/locations")
                                        .headers(TestAuthUtils.withCurrentUser())
                                        .exchange()
                                        .expectStatus()
                                        .isOk()
                                        .expectBody()
                                        .jsonPath("$.length()")
                                        .isEqualTo(0))
                        .sql());
        readsNoConversation(
                "the reason counts",
                requests.measure(
                                client,
                                http -> http.get()
                                        .uri(route() + "/reasons")
                                        .headers(TestAuthUtils.withCurrentUser())
                                        .exchange()
                                        .expectStatus()
                                        .isOk()
                                        .expectBody(Void.class))
                        .sql());
        for (var piece : List.of(inApp, inSlack, waiting)) {
            readsNoConversation(
                    "the detail of " + piece.getId(),
                    requests.measure(
                                    client,
                                    http -> http.get()
                                            .uri(route() + "/" + piece.getId())
                                            .headers(TestAuthUtils.withCurrentUser())
                                            .exchange()
                                            .expectStatus()
                                            .isNotFound()
                                            .expectBody(Void.class))
                            .sql());
            readsNoConversation(
                    "the decisions of " + piece.getId(),
                    requests.measure(
                                    client,
                                    http -> http.get()
                                            .uri(route() + "/" + piece.getId() + "/decisions")
                                            .headers(TestAuthUtils.withCurrentUser())
                                            .exchange()
                                            .expectStatus()
                                            .isNotFound()
                                            .expectBody(Void.class))
                            .sql());
            readsNoConversation(
                    "the lineage of " + piece.getId(),
                    requests.measure(
                                    client,
                                    http -> http.get()
                                            .uri("/workspaces/" + workspace.getWorkspaceSlug()
                                                    + "/practices/reviews/lineage?kind=FEEDBACK&feedbackId="
                                                    + piece.getId())
                                            .headers(TestAuthUtils.withCurrentUser())
                                            .exchange()
                                            .expectStatus()
                                            .isNotFound()
                                            .expectBody(Void.class))
                            .sql());
            for (var action : List.of("/retry", "/recheck"))
                client.post()
                        .uri(route() + "/" + piece.getId() + action)
                        .headers(TestAuthUtils.withCurrentUser())
                        .contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(Map.of())
                        .exchange()
                        .expectStatus()
                        .isNotFound()
                        .expectBody(Void.class);
        }
        readsNoConversation(
                "the review's feedback checks",
                requests.measure(
                                client,
                                http -> http.get()
                                        .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/practices/reviews/"
                                                + reviewId + "/feedback-checks")
                                        .headers(TestAuthUtils.withCurrentUser())
                                        .exchange()
                                        .expectStatus()
                                        .isOk()
                                        .expectBody(Void.class))
                        .sql());
    }

    private static void readsNoConversation(String request, List<String> sql) {
        assertThat(sql)
                .as("the statements of %s", request)
                .isNotEmpty()
                .noneMatch(statement -> CONVERSATION_TABLE
                        .matcher(statement.replace(LOCATION_LITERAL, "''"))
                        .find());
    }

    /** A conversation copy of {@code parent} posted in a Hephaestus message written on {@code surface}. */
    private void shownIn(Feedback parent, UUID conversation, int seq, String surface) {
        UUID entry = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,kind,surface,text,"
                        + "created_at) VALUES (?,?,?,(SELECT account_id FROM conversation WHERE id = ?),?,'ANSWER',?,"
                        + "'Add a focused regression test.',?)",
                entry,
                workspace.getId(),
                conversation,
                conversation,
                seq,
                surface,
                Timestamp.from(AT));
        UUID id = FeedbackIds.copy(parent.getId(), FeedbackCopyKind.CHAT_TURN, 0);
        jdbc.update(
                "INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,chat_state,chat_write_key,"
                        + "chat_write_started_at,chat_posted_at,conversation_entry_id,created_at)"
                        + " VALUES (?,?,?,'CHAT_TURN',0,'POSTED',?,?,?,?,?)",
                id,
                workspace.getId(),
                parent.getId(),
                id.toString(),
                Timestamp.from(AT),
                Timestamp.from(AT),
                entry,
                Timestamp.from(AT));
    }

    @Test
    @WithAdminUser
    void shouldHidePrivateLocationsFromFilters() {
        piece(FeedbackDestination.ON_WORK, FeedbackState.FAILED, null);
        piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        client.get()
                .uri(route() + "?location=PRACTICE_PAGES&size=1")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(0)
                .jsonPath("$.content.length()")
                .isEqualTo(0);
        client.get()
                .uri(route() + "/locations?location=PRACTICE_PAGES")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.length()")
                .isEqualTo(0);
    }

    @Test
    @WithAdminUser
    void shouldSelectOnlyFeedbackThatPartlyReachedTheWorkForTheListAndItsCounts() {
        var failedAfterExposure = piece(FeedbackDestination.ON_WORK, FeedbackState.FAILED, AT);
        var unconfirmedAfterExposure = piece(FeedbackDestination.ON_WORK, FeedbackState.UNCONFIRMED, AT);
        piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        piece(FeedbackDestination.ON_WORK, FeedbackState.FAILED, null);
        piece(FeedbackDestination.CONVERSATION, FeedbackState.UNCONFIRMED, AT);
        client.get()
                .uri(route() + "?partlyDelivered=true&sort=OLDEST")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(2)
                .jsonPath("$.content[*].id")
                .value(ids -> assertThat(ids)
                        .asInstanceOf(InstanceOfAssertFactories.LIST)
                        .containsExactlyInAnyOrder(
                                failedAfterExposure.getId().toString(),
                                unconfirmedAfterExposure.getId().toString()));
        client.get()
                .uri(route() + "?partlyDelivered=false")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(2);
        client.get()
                .uri(route() + "/locations?partlyDelivered=true")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.length()")
                .isEqualTo(1)
                .jsonPath("$[0].count")
                .isEqualTo(2);
    }
}
