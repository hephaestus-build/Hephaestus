package de.tum.cit.aet.hephaestus.work.scm.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.spi.ProviderWriteGuard;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

class ProviderGraphQlClientFactoryTest extends BaseUnitTest {

    private static final String MUTATION = "mutation UpdateThing { updateThing { id } }";
    private static final String QUERY = "query ReadThing { thing { id } }";
    private static final String OPERATION = "scm.graphql.UpdateThing";

    private final ProviderGraphQlClientFactory factory = new ProviderGraphQlClientFactory();
    private final AtomicInteger sent = new AtomicInteger();

    @Mock
    private ProviderWriteGuard guard;

    @Test
    void shouldSendAMutationThatItsGuardAllows() {
        factory.withWriteGuard(client(), guard)
                .document(MUTATION)
                .operationName("UpdateThing")
                .execute()
                .block();

        verify(guard).requireAllowed(OPERATION);
        assertThat(sent).hasValue(1);
    }

    @Test
    void shouldRefuseAMutationOfAClientWithoutAGuard() {
        assertThatThrownBy(() -> client().document(MUTATION)
                        .operationName("UpdateThing")
                        .execute()
                        .block())
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("The client may only read: operation=" + OPERATION);
        assertThat(sent).hasValue(0);
    }

    @Test
    void shouldSendNothingWhenTheGuardRefuses() {
        doThrow(new Refused()).when(guard).requireAllowed(OPERATION);

        assertThatThrownBy(() -> factory.withWriteGuard(client(), guard)
                        .document(MUTATION)
                        .operationName("UpdateThing")
                        .execute()
                        .block())
                .hasRootCauseInstanceOf(Refused.class);
        assertThat(sent).hasValue(0);
    }

    @Test
    void shouldStopTheRetryWhenTheGuardStartsToRefuseBetweenTwoAttempts() {
        doNothing().doThrow(new Refused()).when(guard).requireAllowed(OPERATION);
        var retrying = factory.create(
                WebClient.builder()
                        .baseUrl("https://provider.example.test/graphql")
                        .filter((request, next) -> next.exchange(request).retry(1))
                        .exchangeFunction(request -> {
                            sent.incrementAndGet();
                            return Mono.error(new IllegalStateException("connection lost"));
                        })
                        .build(),
                Mono::just);

        assertThatThrownBy(() -> factory.withWriteGuard(retrying, guard)
                        .document(MUTATION)
                        .operationName("UpdateThing")
                        .execute()
                        .block())
                .hasRootCauseInstanceOf(Refused.class);
        verify(guard, times(2)).requireAllowed(OPERATION);
        assertThat(sent).hasValue(1);
    }

    @Test
    void shouldReadWithoutAGuard() {
        client().document(QUERY).execute().block();

        assertThat(sent).hasValue(1);
    }

    @Test
    void shouldNotAskTheGuardForTheQueryOfADocumentThatAlsoHoldsAMutation() {
        factory.withWriteGuard(client(), guard)
                .document(QUERY + " " + MUTATION)
                .operationName("ReadThing")
                .execute()
                .block();

        verify(guard, never()).requireAllowed(anyString());
        assertThat(sent).hasValue(1);
    }

    private HttpGraphQlClient client() {
        return factory.create(
                WebClient.builder()
                        .baseUrl("https://provider.example.test/graphql")
                        .exchangeFunction(request -> {
                            sent.incrementAndGet();
                            return Mono.just(ClientResponse.create(HttpStatus.OK)
                                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                                    .body("{\"data\":{}}")
                                    .build());
                        })
                        .build(),
                Mono::just);
    }

    private static final class Refused extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }
}
