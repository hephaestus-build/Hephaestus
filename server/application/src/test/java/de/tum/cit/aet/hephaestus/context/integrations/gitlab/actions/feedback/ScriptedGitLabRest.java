package de.tum.cit.aet.hephaestus.context.integrations.gitlab.actions.feedback;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.HttpMessageWriter;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import org.springframework.web.reactive.function.BodyInserter;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

/** GitLab's REST discussions API as scripted answers to the body actually written. */
final class ScriptedGitLabRest implements ExchangeFunction {

    static final JsonMapper JSON = new JsonMapper();

    record Call(
            HttpMethod method,
            String path,
            String body,
            @Nullable String authorization) {
        @SuppressWarnings("unchecked")
        Map<String, Object> json() {
            return (Map<String, Object>) JSON.readValue(body, Map.class);
        }
    }

    private final Function<Call, Mono<ClientResponse>> answers;

    ScriptedGitLabRest(Function<Call, Mono<ClientResponse>> answers) {
        this.answers = answers;
    }

    static Mono<ClientResponse> respond(int status, Object body) {
        return Mono.just(ClientResponse.create(HttpStatus.valueOf(status))
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(body instanceof String text ? text : JSON.writeValueAsString(body))
                .build());
    }

    @Override
    public Mono<ClientResponse> exchange(ClientRequest request) {
        var written = new MockClientHttpRequest(request.method(), request.url());
        request.body()
                .insert(written, new BodyInserter.Context() {
                    @Override
                    public List<HttpMessageWriter<?>> messageWriters() {
                        return ExchangeStrategies.withDefaults().messageWriters();
                    }

                    @Override
                    public Optional<ServerHttpRequest> serverRequest() {
                        return Optional.empty();
                    }

                    @Override
                    public Map<String, Object> hints() {
                        return Map.of();
                    }
                })
                .block();
        String body = written.getBodyAsString().defaultIfEmpty("").block();
        var call = new Call(
                request.method(),
                request.url().getRawPath(),
                body == null ? "" : body,
                request.headers().getFirst(HttpHeaders.AUTHORIZATION));
        return answers.apply(call);
    }
}
