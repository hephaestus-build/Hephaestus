package de.tum.cit.aet.hephaestus.platform.logging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.distribution.CountAtBucket;
import io.micrometer.core.instrument.distribution.HistogramSnapshot;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.micrometer.metrics.autoconfigure.MetricsProperties;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

class HttpRequestMetricsIntegrationTest extends BaseIntegrationTest {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    @Autowired
    @Qualifier("metricsHttpServerUriTagFilter")
    private MeterFilter uriFilter;

    @Autowired
    private MetricsProperties metricsProperties;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private WebTestClient webTestClient;

    @Test
    void shouldRetainMetricsForEveryRegisteredRouteTemplate() {
        var templates = mappings.getHandlerMethods().keySet().stream()
                .flatMap(mapping -> mapping.getPatternValues().stream())
                .collect(Collectors.toSet());

        assertThat(templates.size()).isGreaterThan(100);
        // Leave room for the framework's bounded UNKNOWN/NOT_FOUND/REDIRECTION/root tags and Actuator.
        assertThat(metricsProperties.getWeb().getServer().getMaxUriTags()).isGreaterThan(templates.size() + 8);
        var registry = new SimpleMeterRegistry();
        try {
            registry.config().meterFilter(uriFilter);
            for (String template : templates) {
                registry.timer("http.server.requests", "uri", template).record(() -> {});
                assertThat(registry.find("http.server.requests")
                                .tag("uri", template)
                                .timer())
                        .as("metrics are retained for %s", template)
                        .isNotNull();
            }
        } finally {
            registry.close();
        }
    }

    @Test
    void shouldNotUseUnmatchedRequestPathsAsMetricTags() {
        long before = clientErrors();
        String marker = UUID.randomUUID().toString();
        for (int i = 0; i < 3; i++) {
            webTestClient
                    .get()
                    .uri("/not-a-route/" + marker + "/" + i)
                    .exchange()
                    .expectStatus()
                    .is4xxClientError()
                    .expectBody(Void.class);
        }
        await().atMost(Duration.ofSeconds(10)).until(() -> clientErrors() == before + 3);
        assertThat(meterRegistry.find("http.server.requests").timers())
                .isNotEmpty()
                .noneSatisfy(timer -> assertThat(timer.getId().getTag("uri")).contains(marker));
    }

    /** The server can finish recording a request after the client reads the response. */
    private long clientErrors() {
        return meterRegistry
                .find("http.server.requests")
                .tags("method", "GET", "outcome", "CLIENT_ERROR")
                .timers()
                .stream()
                .mapToLong(Timer::count)
                .sum();
    }

    @Test
    void shouldCountRequestsWithinTheTwoSecondReadObjective() {
        long before = clientErrors();
        webTestClient
                .get()
                .uri("/not-a-route/" + UUID.randomUUID())
                .exchange()
                .expectStatus()
                .is4xxClientError()
                .expectBody(Void.class);
        await().atMost(Duration.ofSeconds(10)).until(() -> clientErrors() == before + 1);
        // The objectives read these bounds: API reads at 2 s, Activity reads at 1 s (hephaestus-alerts.yml).
        assertThat(meterRegistry.find("http.server.requests").timers())
                .isNotEmpty()
                .allSatisfy(timer -> assertThat(
                                Arrays.stream(timer.takeSnapshot().histogramCounts())
                                        .map(bucket -> bucket.bucket(TimeUnit.SECONDS)))
                        .containsExactly(0.025, 0.05, 0.1, 0.25, 0.5, 1.0, 2.0, 5.0, 10.0));

        Timer probe = meterRegistry.timer("http.server.requests", "uri", "/slo-probe/" + UUID.randomUUID());
        probe.record(Duration.ofMillis(100));
        probe.record(Duration.ofSeconds(3));

        HistogramSnapshot snapshot = probe.takeSnapshot();
        assertThat(snapshot.count()).isEqualTo(2);
        CountAtBucket bucket = within(snapshot);
        assertThat(bucket).isNotNull();
        assertThat(bucket.count()).isEqualTo(1.0);
    }

    private static @Nullable CountAtBucket within(HistogramSnapshot snapshot) {
        for (CountAtBucket bucket : snapshot.histogramCounts()) {
            if (bucket.bucket(TimeUnit.SECONDS) == 2.0) return bucket;
        }
        return null;
    }
}
