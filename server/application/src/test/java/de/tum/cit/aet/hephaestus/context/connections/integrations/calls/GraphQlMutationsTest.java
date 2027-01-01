package de.tum.cit.aet.hephaestus.context.connections.integrations.calls;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.graphql.client.ClientGraphQlRequest;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClientInterceptor;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

class GraphQlMutationsTest extends BaseUnitTest {
    private static final String QUERY = "query Read { thing { id } }";
    private static final String MUTATION = "mutation Update { updateThing { id } }";

    @ParameterizedTest
    @CsvSource({
        "read, Read,",
        "read, ,",
        "write, Update, Update",
        "write, , anonymous",
        "both, Read,",
        "both, Update, Update",
        // Nobody can say which of the two runs, so it counts as a write.
        "both, , anonymous",
        "both, Unknown, Unknown",
    })
    void shouldNameTheMutationThatARequestRuns(String kind, @Nullable String operation, @Nullable String mutation) {
        String document = switch (kind) {
            case "read" -> QUERY;
            case "write" -> MUTATION;
            default -> QUERY + " " + MUTATION;
        };

        assertThat(nameOf(document, operation)).isEqualTo(mutation);
    }

    private static @Nullable String nameOf(String document, @Nullable String operation) {
        var name = new AtomicReference<@Nullable String>();
        var client = HttpGraphQlClient.builder(WebClient.builder())
                .interceptor(new GraphQlClientInterceptor() {
                    @Override
                    public Mono<ClientGraphQlResponse> intercept(ClientGraphQlRequest request, Chain chain) {
                        name.set(new GraphQlMutations().nameOf(request));
                        return Mono.empty();
                    }
                })
                .build()
                .document(document);
        if (operation != null) client.operationName(operation);
        client.execute().block();
        return name.get();
    }
}
