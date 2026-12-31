package de.tum.cit.aet.hephaestus.mentoring.feedback.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.review.BoardReviewRows;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.util.HashSet;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The candidate pages of the research export lose no key, repeat none, and read the first key of the window. */
class ResearchFeedbackRepositoryIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ResearchFeedbackRepository rows;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void shouldReadAtMostTheLimitOfTheFeedbackInTheWindowInKeyOrder() {
        databaseTestUtils.cleanDatabase();
        var scm = data.scenario();
        long ws = scm.workspace().getId();
        Long[] accounts = {Objects.requireNonNull(scm.account().getId())};
        var written = new BoardReviewRows(jdbc);
        var at = Instant.now().minusSeconds(3600);
        var expected = new HashSet<UUID>();
        for (int n = 0; n < 5; n++) {
            var result = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, at);
            expected.add(written.feedback(result.getReviewId(), result, "ON_WORK", "DELIVERED", null, true));
        }
        var from = at.minusSeconds(600);
        var to = Instant.now().plusSeconds(600);

        var all = rows.idsInWindow(ws, accounts, from, to, 100);

        assertThat(all).containsExactlyInAnyOrderElementsOf(expected).doesNotHaveDuplicates();
        assertThat(rows.idsInWindow(ws, accounts, from, to, 2)).containsExactlyElementsOf(all.subList(0, 2));
        assertThat(rows.idsInWindow(ws, accounts, to, to.plusSeconds(600), 100)).isEmpty();
    }
}
