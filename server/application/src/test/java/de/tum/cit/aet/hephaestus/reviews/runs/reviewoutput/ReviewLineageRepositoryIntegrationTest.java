package de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckCommunicationRepository;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class ReviewLineageRepositoryIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
    }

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
                INSERT INTO feedback_response(id, workspace_id, account_id, finding_id, resolution, admins_may_read, created_at)
                VALUES (?, ?, ?, ?, 'DISAGREE', ?, clock_timestamp())
                """, UUID.randomUUID(), ws, check.getAboutAccountId(), finding.getId(), visible);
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
}
