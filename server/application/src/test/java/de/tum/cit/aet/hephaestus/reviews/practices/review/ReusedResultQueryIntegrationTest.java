package de.tum.cit.aet.hephaestus.reviews.practices.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.practices.model.Result;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The results that a review reused are read with the workspace in the query, never by id alone (#5291). */
class ReusedResultQueryIntegrationTest extends BaseIntegrationTest {
    private static final Instant AT = Instant.parse("2026-11-01T10:00:00Z");
    private static final Pattern BY_ID_ONLY = Pattern.compile("from result \\w+ where \\w+\\.id in");
    private static final Pattern IN_WORKSPACE =
            Pattern.compile("from result \\w+ where \\w+\\.workspace_id=\\? and \\w+\\.id in");

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReusedResultQuery reused;

    @Autowired
    private SqlStatementCounter statements;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void shouldReadTheReusedResultsWithTheWorkspaceInTheQuery() {
        var scenario = data.scenario();
        Result earlier = data.result(scenario, ResultOutcome.MET, AT);
        // One open result per pair: the later review's result replaces the earlier one.
        jdbc.update(
                "UPDATE result SET ended_at = ?, end_reason = 'REPLACED' WHERE id = ?",
                Timestamp.from(AT.plusSeconds(30)),
                earlier.getId());
        Result later = data.result(scenario, ResultOutcome.MET, AT.plusSeconds(60));
        // The later review kept the earlier observation for its pair instead of judging again.
        assertThat(jdbc.update(
                        "UPDATE review_item SET result_id = ?, state = 'REUSED' WHERE workspace_id = ? AND review_id = ?",
                        earlier.getId(),
                        scenario.workspace().getId(),
                        later.getReviewId()))
                .isOne();

        var measured = statements.measure(() -> reused.of(scenario.workspace().getId(), later.getReviewId()));

        assertThat(measured.value()).extracting(Result::getId).containsExactly(earlier.getId());
        assertThat(measured.sql()).noneMatch(sql -> BY_ID_ONLY.matcher(sql).find());
        assertThat(measured.sql()).anyMatch(sql -> IN_WORKSPACE.matcher(sql).find());
    }
}
