package de.tum.cit.aet.hephaestus.reviews.step;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallBilling.PracticeSession;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallBilling.StepRefused;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository.ReviewJobCall;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ReviewStepCallsTest extends BaseUnitTest {
    private final ReviewStepCalls billing = new ReviewStepCalls(
            mock(OwnerScope.class),
            mock(ReviewStepRepository.class),
            mock(ReviewSnapshotQuery.class),
            mock(PracticeVersions.class));

    @Test
    void shouldEndBillingForTheAttemptWhenTheReviewIsGone() {
        var job = mock(ReviewJobCall.class);
        when(job.reviewId()).thenReturn(UUID.randomUUID());
        var session = new PracticeSession(UUID.randomUUID(), null);
        assertThat(billing.bill(job, 0, session)).isEmpty();
    }

    @Test
    void shouldBillTheFeedbackWriterWithoutAStepOrPractice() {
        var job = mock(ReviewJobCall.class);
        when(job.admitted()).thenReturn(true);
        assertThat(billing.bill(job, 0, null).orElseThrow().session()).isNull();
        assertThatThrownBy(() -> billing.bill(job, 0, new PracticeSession(UUID.randomUUID(), null)))
                .isInstanceOf(StepRefused.class);
    }
}
