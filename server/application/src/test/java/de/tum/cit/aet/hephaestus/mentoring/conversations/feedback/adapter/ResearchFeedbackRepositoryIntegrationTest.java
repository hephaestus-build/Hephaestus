package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentoring.conversations.contract.FeedbackFigures;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

class ResearchFeedbackRepositoryIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private FeedbackFigures feedback;

    @Test
    @Transactional("fixtureTransactionManager")
    void shouldReadOnlyConfirmedDeliveriesInTheWindowAndRefuseAnOversizedWindow() {
        databaseTestUtils.cleanDatabase();
        var scm = data.scenario();
        long ws = scm.workspace().getId();
        long account = Objects.requireNonNull(scm.account().getId());
        var accounts = Set.of(account);

        var at = Instant.now().minusSeconds(3600);
        var expected = new HashSet<UUID>();
        for (int n = 0; n < 5; n++) {
            var check = data.operationalCheck(data.onOtherWork(scm), CheckOutcome.NOT_MET, at);
            expected.add(data.commentAt(check, at));
        }
        data.commentAt(data.check(data.onOtherWork(scm), CheckOutcome.NOT_MET, at), at);
        var from = at.minusSeconds(600);
        var to = Instant.now().plusSeconds(600);

        var all =
                feedback.forResearch(ws, accounts, from, to, 100).orElseThrow().feedback();
        assertThat(all)
                .extracting(FeedbackFigures.FeedbackRow::id)
                .containsExactlyInAnyOrderElementsOf(expected)
                .doesNotHaveDuplicates();
        assertThat(feedback.forResearch(ws, accounts, from, to, 2)).isEmpty();
        assertThat(feedback.forResearch(ws, accounts, to, to.plusSeconds(600), 100)
                        .orElseThrow()
                        .feedback())
                .isEmpty();
    }
}
