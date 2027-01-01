package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.graphql.client.ClientGraphQlRequest;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClientInterceptor;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.json.JacksonJsonDecoder;
import org.springframework.http.codec.json.JacksonJsonEncoder;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

public final class GitLabGraphQlFixture {
    private GitLabGraphQlFixture() {}

    /**
     * The client of the application over a GitLab that gives each request the same answer. Its mapper omits null values
     * and null map entries, as the one of the application does.
     *
     * @param asked receives the variables of each request
     */
    public static HttpGraphQlClient answering(HttpStatus status, String body, List<Map<String, Object>> asked) {
        var omittingNulls = JsonMapper.builder()
                .changeDefaultPropertyInclusion(inclusion -> inclusion
                        .withValueInclusion(JsonInclude.Include.NON_NULL)
                        .withContentInclusion(JsonInclude.Include.NON_NULL))
                .build();
        var calls = GitLabCallsFixture.over(
                GitLabCallsFixture.connected(1L, "https://gitlab.example.test", "synthetic-token"),
                () -> WebClient.builder()
                        .codecs(codecs -> {
                            codecs.defaultCodecs().jacksonJsonEncoder(new JacksonJsonEncoder(omittingNulls));
                            codecs.defaultCodecs().jacksonJsonDecoder(new JacksonJsonDecoder(omittingNulls));
                        })
                        .exchangeFunction(request -> Mono.fromSupplier(() -> ClientResponse.create(status)
                                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                                .body(body)
                                .build())));
        return new GitLabGraphQlClientProvider(calls)
                .forScope(1L, Duration.ofSeconds(5))
                .mutate()
                .interceptor(new GraphQlClientInterceptor() {
                    @Override
                    public Mono<ClientGraphQlResponse> intercept(ClientGraphQlRequest request, Chain chain) {
                        asked.add(request.getVariables());
                        return chain.next(request);
                    }
                })
                .build();
    }
}
