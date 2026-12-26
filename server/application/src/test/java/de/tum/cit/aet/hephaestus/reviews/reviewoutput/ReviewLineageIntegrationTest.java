package de.tum.cit.aet.hephaestus.reviews.reviewoutput;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasis;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewLineageEdgeDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.LineageKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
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
    ProblemRepository problems;

    @Autowired
    FeedbackRepository feedback;

    @Autowired
    FeedbackBasisRepository basis;

    @Autowired
    ReviewLineageRepository rows;

    /** The ids of a review's results, as many as asked for, and none of another workspace's review. */
    @Test
    void shouldListTheIdsOfAReviewsResultsUpToTheLimit() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        long other =
                requireNonNull(data.inAnotherWorkspace(scenario).workspace().getId());

        assertThat(rows.findResultsOfReview(result.getWorkspaceId(), result.getReviewId(), 100))
                .containsExactly(result.getId());
        assertThat(rows.findResultsOfReview(result.getWorkspaceId(), result.getReviewId(), 0))
                .isEmpty();
        assertThat(rows.findResultsOfReview(other, result.getReviewId(), 100)).isEmpty();
    }

    @Test
    void shouldRetainExactProblemBasisWithoutAttributingFeedbackToItsSibling() {
        var result = data.operationalResult(scenario, ResultOutcome.NOT_MET, Instant.now());
        var problem = problems.findByWorkspaceIdAndResultIdOrderByPositionAsc(result.getWorkspaceId(), result.getId())
                .getFirst();
        var sibling = problems.saveAndFlush(Problem.builder()
                .id(UUID.randomUUID())
                .workspaceId(result.getWorkspaceId())
                .resultId(result.getId())
                .position(1)
                .key("problem-2")
                .severity(problem.getSeverity())
                .summary("A different problem")
                .explanation(problem.getExplanation())
                .citations(problem.getCitations())
                .basis(problem.getBasis())
                .build());
        var specific = feedbackFrom(result, problem.getId());
        var wholeResult = feedbackFrom(result, null);

        var graph = lineage.graph(
                result.getWorkspaceId(),
                new ReviewLineageFilterParams(LineageKind.PROBLEM, null, null, null, problem.getId(), null),
                reader());

        assertThat(graph.edges())
                .contains(
                        new ReviewLineageEdgeDTO("problem:" + problem.getId(), "feedback:" + specific, "BASIS"),
                        new ReviewLineageEdgeDTO("result:" + result.getId(), "feedback:" + specific, "BASIS"),
                        new ReviewLineageEdgeDTO("result:" + result.getId(), "feedback:" + wholeResult, "BASIS"));
        assertThat(graph.edges())
                .noneMatch(edge -> edge.relation().equals("BASIS")
                        && (edge.from().equals("problem:" + sibling.getId())
                                || (edge.from().equals("problem:" + problem.getId())
                                        && edge.to().equals("feedback:" + wholeResult))));
    }

    @Test
    void shouldListResultsInTheOrderTheGraphReachesThemWhateverOrderTheirRowsAreStoredIn() {
        var now = Instant.now();
        // Stored oldest first; the feedback rests on them newest first, so the binding order reverses the row order.
        var results = new ArrayList<Result>();
        for (int i = 0; i < 3; i++)
            results.add(data.operationalResult(data.onOtherWork(scenario), ResultOutcome.NOT_MET, now.plusSeconds(i)));
        var bound = results.reversed();
        var developerId = requireNonNull(scenario.account().getId());
        var first = bound.getFirst();
        var piece = feedback.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(first.getWorkspaceId())
                .reviewId(first.getReviewId())
                .itemKind("scm.pull_request")
                .itemId(first.getItemId())
                .developerId(developerId)
                .destination(FeedbackDestination.ON_WORK)
                .state(FeedbackState.WITHHELD)
                .stopReason(FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED)
                .createdAt(first.getRecordedAt())
                .build());
        for (int i = 0; i < bound.size(); i++)
            basis.saveAndFlush(FeedbackBasis.builder()
                    .id(UUID.randomUUID())
                    .workspaceId(first.getWorkspaceId())
                    .feedbackId(piece.getId())
                    .resultId(bound.get(i).getId())
                    .developerId(developerId)
                    .ordinal(i)
                    .build());

        var graph = lineage.graph(
                first.getWorkspaceId(),
                new ReviewLineageFilterParams(LineageKind.FEEDBACK, null, null, null, null, piece.getId()),
                reader());

        assertThat(graph.nodes())
                .filteredOn(node -> node.kind() == LineageKind.RESULT)
                .extracting(node -> node.id())
                .containsExactlyElementsOf(
                        bound.stream().map(r -> "result:" + r.getId()).toList());
    }

    @Test
    void shouldListAnItemsReviewsOrderedAtTheSameMomentInTheSameOrderEachTime(@Autowired JdbcClient jdbc) {
        var orderedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        UUID firstSetup = data.setup(scenario), secondSetup = data.setup(scenario);
        // A personal review interleaved with three operational reviews must not affect their order.
        data.result(scenario, ResultOutcome.NOT_MET, orderedAt);
        var reviewIds = Stream.of(
                        data.resultWithoutPerson(scenario, ResultOutcome.NOT_MET, orderedAt),
                        data.resultInSetup(scenario, ResultOutcome.NOT_MET, orderedAt, version(), firstSetup, true),
                        data.resultInSetup(scenario, ResultOutcome.NOT_MET, orderedAt, version(), secondSetup, true))
                .map(Result::getReviewId)
                .toList();
        var rows = new TeamReviewRows(jdbc);
        reviewIds.forEach(id -> rows.audience(id, ReviewAudience.OPERATIONAL, null));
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

    private static String version() {
        return "version-" + UUID.randomUUID();
    }

    private UUID feedbackFrom(Result result, @Nullable UUID problemId) {
        var developerId = requireNonNull(scenario.account().getId());
        var piece = feedback.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(result.getWorkspaceId())
                .reviewId(result.getReviewId())
                .itemKind("scm.pull_request")
                .itemId(result.getItemId())
                .developerId(developerId)
                .destination(FeedbackDestination.ON_WORK)
                .state(FeedbackState.WITHHELD)
                .stopReason(FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED)
                .createdAt(result.getRecordedAt())
                .build());
        basis.saveAndFlush(FeedbackBasis.builder()
                .id(UUID.randomUUID())
                .workspaceId(result.getWorkspaceId())
                .feedbackId(piece.getId())
                .resultId(result.getId())
                .problemId(problemId)
                .developerId(developerId)
                .ordinal(0)
                .build());
        return piece.getId();
    }

    @Test
    void resultLineageUsesDurableReviewAndProblemIds() {
        var r = data.operationalResult(scenario, ResultOutcome.NOT_MET, Instant.now());
        var graph = lineage.graph(
                r.getWorkspaceId(),
                new ReviewLineageFilterParams(LineageKind.RESULT, null, null, r.getId(), null, null),
                reader());
        assertThat(graph.rootId()).isEqualTo("result:" + r.getId());
        assertThat(graph.nodes())
                .extracting(n -> n.kind())
                .contains(LineageKind.ITEM, LineageKind.REVIEW, LineageKind.RESULT, LineageKind.PROBLEM);
        assertThat(graph.edges())
                .allMatch(e -> graph.nodes().stream().anyMatch(n -> n.id().equals(e.from()))
                        && graph.nodes().stream().anyMatch(n -> n.id().equals(e.to())));
    }

    @Test
    void wrongWorkspaceCannotExpandResult() {
        var r = data.operationalResult(data.scenario(), ResultOutcome.MET, Instant.now());
        assertThatThrownBy(() -> lineage.graph(
                        scenario.workspace().getId(),
                        new ReviewLineageFilterParams(LineageKind.RESULT, null, null, r.getId(), null, null),
                        reader()))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void ambiguousAndMismatchedRootsAreRejected() {
        var r = data.result(scenario, ResultOutcome.MET, Instant.now());
        assertThatThrownBy(() -> lineage.graph(
                        r.getWorkspaceId(),
                        new ReviewLineageFilterParams(LineageKind.RESULT, r.getItemId(), null, r.getId(), null, null),
                        reader()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> lineage.graph(
                        r.getWorkspaceId(),
                        new ReviewLineageFilterParams(LineageKind.REVIEW, null, null, r.getId(), null, null),
                        reader()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
