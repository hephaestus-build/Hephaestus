package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ReviewJobLifecycleTest extends BaseUnitTest {

    private static final Instant AT = Instant.parse("2026-11-16T12:00:00Z");

    @Test
    void shouldStartAQueuedJob() {
        var job = new ReviewJob();
        job.start(AT);

        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
        assertThat(job.getStartedAt()).isEqualTo(AT);
    }

    @Test
    void shouldRefuseToStartAJobThatIsRunningAlready() {
        var job = new ReviewJob();
        job.start(AT);

        assertThatThrownBy(() -> job.start(AT.plusSeconds(1))).isInstanceOf(IllegalStateException.class);
        assertThat(job.getStartedAt()).isEqualTo(AT);
    }

    @Test
    void shouldRefuseToCancelAFailedJob() {
        var job = new ReviewJob();
        job.fail(AT);

        assertThatThrownBy(() -> job.cancel(ReviewJobCancellationReason.DRAIN_GRACEFUL, "cancelled", AT))
                .isInstanceOf(IllegalStateException.class);
        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
    }

    @ParameterizedTest
    @CsvSource({
        // status, the claim that asks, and whether it holds the job or held it when the job ended
        "RUNNING, SAME, true, false",
        "QUEUED, SAME, false, false",
        "COMPLETED, SAME, false, true",
        "FAILED, SAME, false, true",
        "TIMED_OUT, SAME, false, true",
        "CANCELLED, SAME, false, true",
        "RUNNING, EARLIER, false, false",
        "CANCELLED, EARLIER, false, false",
        "RUNNING, OTHER_RUN, false, false",
        "CANCELLED, OTHER_RUN, false, false",
    })
    void shouldSayWhichClaimHoldsAJobAndWhichHeldItAtItsEnd(
            ReviewJobStatus status, String claim, boolean holds, boolean held) {
        var job = RuntimeJobTestData.attempt(new ReviewJob(), 2);
        job.setRunId(UUID.randomUUID());
        ReviewJobFixtures.withStatus(job, status);
        UUID run = claim.equals("OTHER_RUN") ? UUID.randomUUID() : job.getRunId();
        int attempt = claim.equals("EARLIER") ? 1 : 2;

        assertThat(job.isHeldBy(run, attempt)).isEqualTo(holds);
        assertThat(job.endedUnder(run, attempt)).isEqualTo(held);
    }

    @Test
    void shouldLetNoClaimHoldAJobThatNoClaimTook() {
        var job = new ReviewJob();
        job.setRunId(UUID.randomUUID());

        assertThat(job.getAttempt()).isEqualTo(-1);
        assertThat(job.isHeldBy(job.getRunId(), 0)).isFalse();
        assertThat(job.isHeldBy(job.getRunId(), -1)).isFalse();
    }
}
