package de.tum.cit.aet.hephaestus.reviews.reviewoutput;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.mentoring.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentoring.feedback.TextSource;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.problem.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewLineageEdgeDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.LineageKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

class ReviewLineageIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    Scenario scenario;

    /** The reader of a lineage. None of these reviews is a trial, so every admin reads them alike. */
    private long reader() {
        return Objects.requireNonNull(scenario.account().getId());
    }

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
    }

    String root() {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug();
    }

    WebTestClient.ResponseSpec get(String path) {
        return http.get()
                .uri(root() + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange();
    }

    @Autowired
    ReviewLineageService lineage;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    FindingRepository findings;

    @Autowired
    FeedbackRepository feedback;

    @Autowired
    FeedbackBasisRepository basis;

    @Autowired
    ReviewLineageRepository rows;

    /** The ids of a review's checks, as many as asked for, and none of another workspace's review. */
    @Test
    void shouldListTheIdsOfAReviewsResultsUpToTheLimit() {
        var check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        long other =
                requireNonNull(data.inAnotherWorkspace(scenario).workspace().getId());

        assertThat(rows.findResultsOfReview(check.getWorkspaceId(), check.getReviewId(), 100))
                .containsExactly(check.getId());
        assertThat(rows.findResultsOfReview(check.getWorkspaceId(), check.getReviewId(), 0))
                .isEmpty();
        assertThat(rows.findResultsOfReview(other, check.getReviewId(), 100)).isEmpty();
    }

    @Test
    void shouldRetainExactProblemBasisWithoutAttributingFeedbackToItsSibling() {
        var check = data.operationalCheck(scenario, CheckOutcome.NOT_MET, Instant.now());
        var problem = findings.findSeen(check.getWorkspaceId(), List.of(check.getId()))
                .getFirst();
        var sibling = ReviewIntegrationData.seeAnotherProblem(jdbc, check.getId(), problem.requireProblemId());
        var specific = feedbackFrom(check, problem.requireProblemId());
        var wholeCheck = feedbackFrom(check, null);

        var graph = lineage.graph(
                check.getWorkspaceId(),
                new ReviewLineageFilterParams(LineageKind.PROBLEM, null, null, null, problem.requireProblemId(), null),
                reader());

        assertThat(graph.edges())
                .contains(
                        new ReviewLineageEdgeDTO(
                                "problem:" + problem.requireProblemId(), "feedback:" + specific, "BASIS"),
                        new ReviewLineageEdgeDTO("check:" + check.getId(), "feedback:" + specific, "BASIS"),
                        new ReviewLineageEdgeDTO("check:" + check.getId(), "feedback:" + wholeCheck, "BASIS"));
        assertThat(graph.edges())
                .noneMatch(edge -> edge.relation().equals("BASIS")
                        && (edge.from().equals("problem:" + sibling)
                                || (edge.from().equals("problem:" + problem.requireProblemId())
                                        && edge.to().equals("feedback:" + wholeCheck))));
    }

    @Test
    void shouldListResultsInTheOrderTheGraphReachesThemWhateverOrderTheirRowsAreStoredIn() {
        var now = Instant.now();
        // Stored oldest first; the feedback rests on them newest first, so the binding order reverses the row order.
        var checks = new ArrayList<ReviewCheck>();
        for (int i = 0; i < 3; i++)
            checks.add(data.operationalCheck(data.onOtherWork(scenario), CheckOutcome.NOT_MET, now.plusSeconds(i)));
        var bound = checks.reversed();
        var developerId = requireNonNull(scenario.account().getId());
        var first = bound.getFirst();
        var piece = feedback.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(first.getWorkspaceId())
                .reviewId(first.getReviewId())
                .itemKind("github.pull_request")
                .itemId(first.getItemId())
                .developerId(developerId)
                .destination(FeedbackDestination.ON_WORK)
                .state(FeedbackState.WITHHELD)
                .stopReason(FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED)
                .createdAt(first.getRecordedAt())
                .build());
        for (int i = 0; i < bound.size(); i++)
            basis.saveAndFlush(TextSource.builder()
                    .id(UUID.randomUUID())
                    .workspaceId(first.getWorkspaceId())
                    .feedbackId(piece.getId())
                    .checkId(bound.get(i).getId())
                    .developerId(developerId)
                    .ordinal(i)
                    .build());

        var graph = lineage.graph(
                first.getWorkspaceId(),
                new ReviewLineageFilterParams(LineageKind.FEEDBACK, null, null, null, null, piece.getId()),
                reader());

        assertThat(graph.nodes())
                .filteredOn(node -> node.kind() == LineageKind.CHECK)
                .extracting(node -> node.id())
                .containsExactlyElementsOf(
                        bound.stream().map(r -> "check:" + r.getId()).toList());
    }

    @Test
    void shouldListAnItemsReviewsOrderedAtTheSameMomentInTheSameOrderEachTime() {
        var orderedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        // A personal review interleaved with three operational reviews must not affect their order.
        data.check(scenario, CheckOutcome.NOT_MET, orderedAt);
        var reviewIds = Stream.generate(() -> data.operationalCheck(scenario, CheckOutcome.NOT_MET, orderedAt))
                .limit(3)
                .map(ReviewCheck::getReviewId)
                .toList();
        // PostgreSQL orders uuids byte by byte, as their lowercase strings compare.
        var newestIdFirst = reviewIds.stream()
                .sorted(Comparator.comparing(UUID::toString).reversed())
                .map(id -> "review:" + id)
                .toList();
        var filter =
                new ReviewLineageFilterParams(LineageKind.ITEM, scenario.item().getId(), null, null, null, null);

        for (int read = 0; read < 2; read++)
            assertThat(lineage.graph(scenario.workspace().getId(), filter, reader())
                            .nodes())
                    .filteredOn(node -> node.kind() == LineageKind.REVIEW)
                    .extracting(node -> node.id())
                    .containsExactlyElementsOf(newestIdFirst);
    }

    private UUID feedbackFrom(ReviewCheck check, @Nullable UUID problemId) {
        var developerId = requireNonNull(scenario.account().getId());
        var piece = feedback.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(check.getWorkspaceId())
                .reviewId(check.getReviewId())
                .itemKind("github.pull_request")
                .itemId(check.getItemId())
                .developerId(developerId)
                .destination(FeedbackDestination.ON_WORK)
                .state(FeedbackState.WITHHELD)
                .stopReason(FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED)
                .createdAt(check.getRecordedAt())
                .build());
        basis.saveAndFlush(TextSource.builder()
                .id(UUID.randomUUID())
                .workspaceId(check.getWorkspaceId())
                .feedbackId(piece.getId())
                .checkId(check.getId())
                .problemId(problemId)
                .developerId(developerId)
                .ordinal(0)
                .build());
        return piece.getId();
    }

    @Test
    void checkLineageUsesDurableReviewAndProblemIds() {
        var r = data.operationalCheck(scenario, CheckOutcome.NOT_MET, Instant.now());
        var graph = lineage.graph(
                r.getWorkspaceId(),
                new ReviewLineageFilterParams(LineageKind.CHECK, null, null, r.getId(), null, null),
                reader());
        assertThat(graph.rootId()).isEqualTo("check:" + r.getId());
        assertThat(graph.nodes())
                .extracting(n -> n.kind())
                .contains(LineageKind.ITEM, LineageKind.REVIEW, LineageKind.CHECK, LineageKind.PROBLEM);
        assertThat(graph.edges())
                .allMatch(e -> graph.nodes().stream().anyMatch(n -> n.id().equals(e.from()))
                        && graph.nodes().stream().anyMatch(n -> n.id().equals(e.to())));
    }

    @Test
    void wrongWorkspaceCannotExpandCheck() {
        var r = data.operationalCheck(data.scenario(), CheckOutcome.MET, Instant.now());
        assertThatThrownBy(() -> lineage.graph(
                        scenario.workspace().getId(),
                        new ReviewLineageFilterParams(LineageKind.CHECK, null, null, r.getId(), null, null),
                        reader()))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void ambiguousAndMismatchedRootsAreRejected() {
        var r = data.check(scenario, CheckOutcome.MET, Instant.now());
        assertThatThrownBy(() -> lineage.graph(
                        r.getWorkspaceId(),
                        new ReviewLineageFilterParams(LineageKind.CHECK, r.getItemId(), null, r.getId(), null, null),
                        reader()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> lineage.graph(
                        r.getWorkspaceId(),
                        new ReviewLineageFilterParams(LineageKind.REVIEW, null, null, r.getId(), null, null),
                        reader()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
