package de.tum.cit.aet.hephaestus.reviews.checks;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.evidence.Retention;
import de.tum.cit.aet.hephaestus.organizations.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.privacy.checks.CheckRetentionService;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class FeedbackRetentionIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private CheckRetentionService retention;

    @Autowired
    private Retention history;

    @Autowired
    private CheckRepository checks;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate rows;

    @Test
    void shouldKeepTheWorkTogetherThroughItsLatestResponseAndExpireOtherWorkIndependently() {
        var scenario = data.scenario();
        long workspace = scenario.workspace().getId();
        var cutoff = history.historyCutoff(Instant.now()).truncatedTo(ChronoUnit.SECONDS);
        var earlier = data.check(scenario, CheckOutcome.MET, cutoff.minusSeconds(10));
        var disputed = data.check(scenario, CheckOutcome.NOT_MET, cutoff.minusSeconds(5));
        var inactive = data.check(data.onOtherWork(scenario), CheckOutcome.MET, cutoff);
        var finding = data.commentAt(disputed, cutoff);
        var response = PracticeModelTestFixtures.response(rows, disputed, "That branch has a test.");

        retention.purgeWorkspace(workspace, cutoff);
        assertThat(checks.existsById(inactive.getId())).isFalse();
        assertThat(checks.existsById(earlier.getId())).isTrue();
        assertThat(checks.existsById(disputed.getId())).isTrue();
        assertThat(rows.queryForObject(
                        "SELECT feedback_id FROM feedback_response WHERE workspace_id=? AND id=?",
                        UUID.class,
                        workspace,
                        response))
                .isEqualTo(finding);

        retention.purgeWorkspace(workspace, Instant.now().plusSeconds(1));
        assertThat(checks.existsById(earlier.getId())).isFalse();
        assertThat(checks.existsById(disputed.getId())).isFalse();
        assertThat(rows.queryForObject(
                        "SELECT count(*) FROM feedback_response WHERE workspace_id=? AND id=?",
                        Integer.class,
                        workspace,
                        response))
                .isZero();
    }

    @Test
    void shouldKeepReplacedChecksUntilTheLastConfirmedDeliveryExpires() {
        var scenario = data.scenario();
        long workspace = scenario.workspace().getId();
        var cutoff = history.historyCutoff(Instant.now()).truncatedTo(ChronoUnit.SECONDS);
        var older = data.check(scenario, CheckOutcome.MET, cutoff.minusSeconds(10));
        var newer = data.check(scenario, CheckOutcome.NOT_MET, cutoff.minusSeconds(5));
        data.commentAt(newer, cutoff.plusSeconds(1));
        retention.purgeWorkspace(workspace, cutoff);
        assertThat(checks.existsById(older.getId())).isTrue();
        assertThat(checks.existsById(newer.getId())).isTrue();
        retention.purgeWorkspace(workspace, cutoff.plusSeconds(1));
        assertThat(checks.existsById(older.getId())).isFalse();
        assertThat(checks.existsById(newer.getId())).isFalse();
    }
}
