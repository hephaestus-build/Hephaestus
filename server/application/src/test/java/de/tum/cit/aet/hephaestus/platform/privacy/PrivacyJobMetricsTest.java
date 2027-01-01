package de.tum.cit.aet.hephaestus.platform.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import de.tum.cit.aet.hephaestus.platform.privacy.PrivacyJobMetrics.Job;
import de.tum.cit.aet.hephaestus.platform.privacy.PrivacyJobMetrics.Outcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class PrivacyJobMetricsTest extends BaseUnitTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final PrivacyJobMetrics metrics = new PrivacyJobMetrics(registry);

    @Test
    void recordsCompletedAndAffectedCountersPerJob() {
        metrics.record(Job.EXPORT_GENERATION, Outcome.FAILURE);
        metrics.cleanup("example").ended(2, true);
        metrics.recordAffected(Job.EXPORT_GENERATION, 3);

        assertThat(registry.get("privacy.job.completed")
                        .tags("job", "export_generation", "outcome", "failure")
                        .counter()
                        .count())
                .isEqualTo(1);
        assertThat(registry.get("privacy.job.completed")
                        .tags("job", "example", "outcome", "success")
                        .counter()
                        .count())
                .isEqualTo(1);
        assertThat(registry.get("privacy.job.affected")
                        .tag("job", "export_generation")
                        .counter()
                        .count())
                .isEqualTo(3);
    }

    @Test
    void shouldRejectANameWhenAnotherCleanupOrAnAccountJobUsesIt() {
        metrics.cleanup("example");

        assertThatIllegalStateException()
                .isThrownBy(() -> metrics.cleanup("example"))
                .withMessageContaining("example");
        assertThatIllegalStateException()
                .isThrownBy(() -> metrics.cleanup("account_erasure"))
                .withMessageContaining("account_erasure");
    }

    @Test
    void carriesNoTagBeyondTheBoundedJobAndOutcomeDimensions() {
        metrics.record(Job.ACCOUNT_ERASURE, Outcome.SUCCESS);
        metrics.recordAffected(Job.ACCOUNT_ERASURE, 1);

        assertThat(registry.get("privacy.job.completed").counter().getId().getTags())
                .extracting(Tag::getKey)
                .containsExactly("job", "outcome");
        assertThat(registry.get("privacy.job.affected").counter().getId().getTags())
                .extracting(Tag::getKey)
                .containsExactly("job");
    }
}
