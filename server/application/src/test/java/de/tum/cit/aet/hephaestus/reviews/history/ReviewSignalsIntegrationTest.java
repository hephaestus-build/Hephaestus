package de.tum.cit.aet.hephaestus.reviews.history;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardAnswerRows;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.support.TransactionTemplate;

class ReviewSignalsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @ParameterizedTest
    @CsvSource({"true,false", "false,true", "true,true"})
    void shouldFindAReviewOnceWhileItsAnswerOrItsFindingIsDisputed(
            boolean onAnswer,
            boolean onFinding,
            @Autowired ReviewQueries reviews,
            @Autowired OwnerScope owners,
            @Autowired TransactionTemplate transactions) {
        databaseTestUtils.cleanDatabase();
        var scenario = data.scenario();
        var review = data.answered(scenario, Instant.now(), ReviewAudience.OPERATIONAL);
        data.answered(data.onOtherWork(scenario), Instant.now(), ReviewAudience.OPERATIONAL);
        long ws = review.getWorkspaceId();
        long person = Objects.requireNonNull(scenario.account().getId());
        var every = new ReviewFilterParams(null, null, null, null, null, null, null, null, null);
        Supplier<List<UUID>> found = () -> Objects.requireNonNull(transactions.execute(_ -> {
            owners.keepWorkspaceJob(ws);
            return reviews.attempts(ws, every, ReviewSignals.Signal.DISPUTED, null, PageRequest.ofSize(10)).stream()
                    .map(ReviewSignals.Attempt::reviewId)
                    .toList();
        }));
        assertThat(found.get()).isEmpty();

        UUID answer = BoardAnswerRows.answerOf(review.getId());
        UUID finding = BoardAnswerRows.findingVersionOf(review.getId());
        if (onAnswer) data.disputeAnswer(ws, answer, person);
        if (onFinding) data.disputeFinding(ws, finding, person, "It is tested elsewhere.", Instant.now());
        assertThat(found.get()).containsExactly(review.getId());

        data.keepDisputed(ws, person);
        assertThat(found.get()).isEmpty();
    }
}
