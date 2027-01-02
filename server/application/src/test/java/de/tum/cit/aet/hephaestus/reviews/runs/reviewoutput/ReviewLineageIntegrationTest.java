package de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckCommunicationRepository;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.LineageKind;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.reviewoutput.ReviewLineageFilterParams;
import de.tum.cit.aet.hephaestus.reviews.findings.reviewoutput.dto.ReviewLineageEdgeDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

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
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    @Autowired
    FindingRepository findings;

    @Autowired
    ReviewLineageRepository rows;

    /** The ids of a review's checks, as many as asked for, and none of another workspace's review. */
    @Test
    void shouldListTheIdsOfAReviewsResultsUpToTheLimit() {
        var check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        long other =
                requireNonNull(data.inAnotherWorkspace(scenario).workspace().getId());

        assertThat(rows.findChecksOfReview(check.getWorkspaceId(), check.getReviewId(), 100))
                .containsExactly(check.getId());
        assertThat(rows.findChecksOfReview(check.getWorkspaceId(), check.getReviewId(), 0))
                .isEmpty();
        assertThat(rows.findChecksOfReview(other, check.getReviewId(), 100)).isEmpty();
    }

    @Test
    void shouldFilterOnlyByTheLatestSharedAnswer(
            @Autowired CheckCommunicationRepository communication,
            @Autowired OwnerScope owners,
            @Autowired TransactionTemplate transactions) {
        var check = data.operationalCheck(scenario, CheckOutcome.NOT_MET, Instant.now());
        long ws = check.getWorkspaceId();
        var ids = List.of(check.getId());
        var finding = findings.findSeen(ws, ids).getFirst();
        data.comment(check, finding);
        for (boolean visible : List.of(true, false)) {
            jdbc.update("""
                INSERT INTO feedback_response(id, workspace_id, feedback_id, resolution, admins_may_read, created_at)
                VALUES (?, ?, ?, 'DISAGREE', ?, clock_timestamp())
                """, UUID.randomUUID(), ws, finding.getId(), visible);
            transactions.executeWithoutResult(status -> {
                owners.keepWorkspaceJob(ws);
                var page = PageRequest.ofSize(10);
                assertThat(communication.matchingAnswers(ws, ids, "HELPFUL", page))
                        .isEmpty();
                for (String signal : List.of("ANSWERED", "DISAGREE")) {
                    var answers = communication.matchingAnswers(ws, ids, signal, page);
                    if (visible) {
                        assertThat(answers).singleElement().satisfies(answer -> {
                            assertThat(answer.getCheckId()).isEqualTo(check.getId());
                            assertThat(answer.getFindingId()).isEqualTo(finding.getId());
                        });
                    } else {
                        assertThat(answers).isEmpty();
                    }
                }
            });
        }
    }

    @Test
    void shouldRetainExactProblemBasisWithoutAttributingFeedbackToItsSibling() {
        var check = data.operationalCheck(scenario, CheckOutcome.NOT_MET, Instant.now());
        var problem = findings.findSeen(check.getWorkspaceId(), List.of(check.getId()))
                .getFirst();
        var sibling = ReviewIntegrationData.seeAnotherProblem(jdbc, check.getId(), problem.requireProblemId());
        var specific = problem.getId();
        data.comment(check, problem);

        var graph = lineage.graph(
                check.getWorkspaceId(),
                new ReviewLineageFilterParams(LineageKind.PROBLEM, null, null, null, problem.requireProblemId(), null),
                reader());

        assertThat(graph.edges())
                .contains(
                        new ReviewLineageEdgeDTO(
                                "problem:" + problem.requireProblemId(), "feedback:" + specific, "BASIS"),
                        new ReviewLineageEdgeDTO("check:" + check.getId(), "feedback:" + specific, "BASIS"));
        assertThat(graph.edges())
                .noneMatch(
                        edge -> edge.relation().equals("BASIS") && edge.from().equals("problem:" + sibling));
    }

    @Test
    void aFeedbackRootOpensOnlyTheCheckOfItsFinding() {
        var check = data.operationalCheck(scenario, CheckOutcome.NOT_MET, Instant.now());
        var finding = findings.findSeen(check.getWorkspaceId(), List.of(check.getId()))
                .getFirst();
        var filter = new ReviewLineageFilterParams(LineageKind.FEEDBACK, null, null, null, null, finding.getId());
        assertThatThrownBy(() -> lineage.graph(check.getWorkspaceId(), filter, reader()))
                .isInstanceOf(EntityNotFoundException.class);
        data.comment(check, finding);
        assertThat(lineage.graph(check.getWorkspaceId(), filter, reader()).nodes())
                .filteredOn(node -> node.kind() == LineageKind.CHECK)
                .extracting(node -> node.id())
                .containsExactly("check:" + check.getId());
        var other = data.inAnotherWorkspace(scenario);
        assertThatThrownBy(() -> lineage.graph(other.workspace().getId(), filter, reader()))
                .isInstanceOf(EntityNotFoundException.class);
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
