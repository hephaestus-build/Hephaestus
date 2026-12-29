package de.tum.cit.aet.hephaestus.reviews.step;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallBilling.PracticeSession;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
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
            mock(Practices.class));

    @Test
    void shouldEndBillingForTheAttemptWhenTheReviewIsGone() {
        var job = mock(ReviewJobCall.class);
        when(job.reviewId()).thenReturn(UUID.randomUUID());
        var session = new PracticeSession(UUID.randomUUID(), null);
        assertThat(billing.bill(job, 0, session)).isEmpty();
    }

    @Test
    void shouldEndBillingAfterTheReviewSeals() {
        var job = mock(ReviewJobCall.class);
        when(job.admitted()).thenReturn(true);
        assertThat(billing.bill(job, 0, null)).isEmpty();
        assertThat(billing.bill(job, 0, new PracticeSession(UUID.randomUUID(), null)))
                .isEmpty();
    }
}
