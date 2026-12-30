package de.tum.cit.aet.hephaestus.reviews.job;

import static de.tum.cit.aet.hephaestus.testconfig.TestEntities.workspace;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ReviewJobTelemetryTest {

    @Test
    void shouldGiveEachPhaseBucketsThatHoldAReviewOfMinutes() {
        var registry = new SimpleMeterRegistry();
        new ReviewJobTelemetry(registry, Tracer.NOOP);

        assertThat(registry.get("agent.job.duration").timers())
                .isNotEmpty()
                .allSatisfy(timer -> assertThat(
                                Arrays.stream(timer.takeSnapshot().histogramCounts())
                                        .map(bucket -> bucket.bucket(TimeUnit.SECONDS)))
                        .containsExactly(
                                1.0, 5.0, 30.0, 60.0, 120.0, 300.0, 600.0, 900.0, 1200.0, 1800.0, 3600.0, 7200.0,
                                14400.0));
    }

    @Test
    void shouldExposeOnlyBoundedLifecycleLabelsWhenRecordingTerminalJob() {
        var registry = new SimpleMeterRegistry();
        var telemetry = new ReviewJobTelemetry(registry, Tracer.NOOP);
        var job = new ReviewJob();
        RuntimeJobTestData.initialize(job, workspace(42L).getId());
        job.setTraceId("a".repeat(32));

        telemetry.terminal(job, ReviewJobStatus.COMPLETED, Duration.ofSeconds(3));

        assertThat(registry.get("agent.job.total")
                        .tag("outcome", "completed")
                        .counter()
                        .count())
                .isEqualTo(1);
        var timer = registry.get("agent.job.duration").tag("phase", "total").timer();
        assertThat(timer.getId().getTags()).extracting(tag -> tag.getKey()).containsExactly("phase");
        assertThat(timer.totalTime(TimeUnit.SECONDS)).isEqualTo(3);
        assertThat(registry.getMeters())
                .allSatisfy(meter -> assertThat(meter.getId().getTag("job.id")).isNull());
    }
}
