package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.context.sync.MutableClock;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import reactor.core.publisher.Mono;

/** One refusal teaches the limit of one route of one server, for each workspace that uses the server. */
class OutlineLimitsTest extends BaseUnitTest {
    private static final String SERVER = "https://wiki.example.com";
    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    private final List<String> sent = new ArrayList<>();
    private boolean limited = true;

    private final ExchangeFunction outline = request -> {
        String route = request.url().getPath();
        sent.add(route);
        if (limited && (route.endsWith(".export") || route.endsWith(".create"))) {
            return Mono.just(ClientResponse.create(HttpStatus.TOO_MANY_REQUESTS)
                    .header("Retry-After", "29.4")
                    .header("RateLimit-Limit", "25")
                    .header("RateLimit-Remaining", "0")
                    .header("RateLimit-Reset", "Tue Dec 22 2026 12:00:29 GMT+0000 (Coordinated Universal Time)")
                    .build());
        }
        return Mono.just(ClientResponse.create(HttpStatus.OK)
                .header("Content-Type", "application/json")
                .body(route.endsWith(".export") ? "{\"data\":\"# body\"}" : "{\"data\":[]}")
                .build());
    };

    @Test
    void shouldSendNothingMoreToALimitedRouteUntilItsWaitIsOver() {
        var clock = new MutableClock(NOW, ZoneOffset.UTC);
        var client = OutlineClientFixture.client(outline, clock, SERVER);

        assertLimited(() -> client.exportDocument(SERVER, "first workspace", "doc-1"));
        assertLimited(() -> client.exportDocument(SERVER, "second workspace", "doc-2"));
        assertThat(client.listCollections(SERVER, "first workspace", Supplier::get))
                .isEmpty();
        assertThat(sent).containsExactly("/api/documents.export", "/api/collections.list");

        limited = false;
        clock.advance(Duration.ofSeconds(30));
        assertThat(client.exportDocument(SERVER, "first workspace", "doc-1")).isEqualTo("# body");
    }

    /** The policy approves both forms of the address, so two workspaces can store one server in two ways. */
    @Test
    void shouldKnowOneServerWithAndWithoutItsUsualPort() {
        var client = OutlineClientFixture.client(outline, new MutableClock(NOW, ZoneOffset.UTC), SERVER);

        assertLimited(() -> client.exportDocument(SERVER + ":443", "first workspace", "doc-1"));
        assertLimited(() -> client.exportDocument(SERVER, "second workspace", "doc-2"));

        assertThat(sent).containsExactly("/api/documents.export");
    }

    @Test
    void shouldLogTheRouteAndTheEndOfEachRefusalAndNoAddress() {
        var logger = (Logger) LoggerFactory.getLogger(OutlineLimits.class);
        var lines = new ListAppender<ILoggingEvent>();
        lines.start();
        logger.addAppender(lines);
        try {
            var client = OutlineClientFixture.client(outline, new MutableClock(NOW, ZoneOffset.UTC), SERVER);
            assertLimited(() -> client.exportDocument(SERVER, "key", "doc-1"));
            assertLimited(() -> client.exportDocument(SERVER, "key", "doc-2"));
        } finally {
            logger.detachAppender(lines);
            lines.stop();
        }

        assertThat(lines.list)
                .extracting(ILoggingEvent::getFormattedMessage)
                .containsExactly("Outline limits our calls: route=/api/documents.export, until=" + NOW.plusSeconds(30));
    }

    @Test
    void shouldSendALimitedWriteOnce() {
        var client = OutlineClientFixture.client(outline, new MutableClock(NOW, ZoneOffset.UTC), SERVER);

        assertLimited(() -> client.createWebhookSubscription(
                SERVER, "key", "name", "https://hooks.example.com", "secret", List.of("documents.update")));

        assertThat(sent).containsExactly("/api/webhookSubscriptions.create");
    }

    @Test
    void shouldShowTheLongestWaitOfTheServerOnly() {
        var clock = new MutableClock(NOW, ZoneOffset.UTC);
        var limits = OutlineClientFixture.limits(clock);
        assertThat(limits.latestLimit(SERVER)).isEmpty();

        assertLimited(
                () -> limits.refused(SERVER, "/api/documents.export", OutlineClientFixture.refusal("29.4", "25")));

        assertThat(limits.latestLimit(SERVER + "/")).hasValueSatisfying(last -> {
            assertThat(last.limit()).isEqualTo(25);
            assertThat(last.observedAt()).isEqualTo(NOW);
            assertThat(last.throttledUntil()).isEqualTo(NOW.plusSeconds(30));
        });
        assertThat(limits.latestLimit("https://wiki.example.com.other.example.org"))
                .isEmpty();
    }

    private static void assertLimited(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(
                        ThrottleException.class,
                        // Outline names fractions of a second. The wait is rounded up.
                        limit -> assertThat(limit.until()).isEqualTo(NOW.plusSeconds(30)));
    }
}
