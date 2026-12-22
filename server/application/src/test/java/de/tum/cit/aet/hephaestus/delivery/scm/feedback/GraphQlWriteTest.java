package de.tum.cit.aet.hephaestus.delivery.scm.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.delivery.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.common.ProviderGraphQlClientFactory;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlTransportException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/** The record of a refused write: held if nothing left the server, unknown if an attempt did. */
class GraphQlWriteTest extends BaseUnitTest {

    private final AtomicBoolean silent = new AtomicBoolean();
    private final AtomicInteger sent = new AtomicInteger();

    @Test
    void shouldReturnTheAnswerOfAnAllowedWrite() {
        assertThat(send(false)).isNotNull();
        assertThat(sent).hasValue(1);
    }

    @Test
    void shouldThrowTheRefusalItselfWhenNothingLeftTheServer() {
        silent.set(true);

        assertThatThrownBy(() -> send(false)).isInstanceOf(OutboundEgressSuppressedException.class);
        assertThat(sent).hasValue(0);
    }

    @Test
    void shouldKeepTheOutcomeUnknownWhenOnlyTheRepetitionIsRefused() {
        assertThatThrownBy(() -> send(true))
                .isInstanceOf(GraphQlTransportException.class)
                .hasCauseInstanceOf(OutboundEgressSuppressedException.class);
        assertThat(sent).hasValue(1);
    }

    /** With {@code lost}, silent mode starts while the first attempt runs, and the answer to that attempt is lost. */
    private @Nullable ClientGraphQlResponse send(boolean lost) {
        var write = new GraphQlWrite(EgressGuards.of(silent::get, () -> false));
        var factory = new ProviderGraphQlClientFactory();
        var client = factory.create(
                WebClient.builder()
                        .baseUrl("https://provider.example.test/graphql")
                        .filter((request, next) -> next.exchange(request).retry(1))
                        .exchangeFunction(request -> {
                            sent.incrementAndGet();
                            silent.set(lost);
                            return lost
                                    ? Mono.error(new IllegalStateException("connection lost"))
                                    : Mono.just(ClientResponse.create(HttpStatus.OK)
                                            .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                                            .body("{\"data\":{}}")
                                            .build());
                        })
                        .build(),
                Mono::just);
        return write.send(
                factory.withWriteGuard(client, write).document("mutation UpdateThing { updateThing { id } }"),
                Duration.ofSeconds(5));
    }
}
