package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.GraphQlResponseStubValidator;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.GraphQlResponseStubValidator.Vendor;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.graphql.client.ClientGraphQlRequest;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClientInterceptor;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import reactor.core.publisher.Mono;

/** Replay the final HTTP replies, after transport retries. Keep the application's documents and response codecs. */
public final class GraphQlReplay implements GraphQlClientInterceptor {

    private final AdapterReplay recording;
    private final Vendor vendor;
    private final String operation;
    private final String root;
    private final List<String> cursors = new ArrayList<>();
    private List<String> pages = List.of();
    private int requests;

    public GraphQlReplay(AdapterReplay recording, Vendor vendor, String operation, String root) {
        this.recording = recording;
        this.vendor = vendor;
        this.operation = operation;
        this.root = root;
    }

    public HttpGraphQlClient client(HttpGraphQlClient applicationClient) {
        return applicationClient
                .mutate()
                .url("https://adapter.example.test/graphql")
                .webClient(
                        builder -> builder.filters(filters -> filters.addFirst((request, next) -> Mono.just(reply()))))
                .interceptor(this)
                .build();
    }

    /** For a client that repeats a reply itself, so {@link #serve} names each reply that it gets. */
    public ExchangeFunction replies() {
        return request -> Mono.fromSupplier(this::reply);
    }

    public HttpGraphQlClient recorded(HttpGraphQlClient client) {
        return client.mutate().interceptor(this).build();
    }

    public void serve(String... names) {
        pages = List.of(names);
        requests = 0;
        cursors.clear();
    }

    private ClientResponse reply() {
        var response = recording.response(pages.get(requests++));
        return ClientResponse.create(HttpStatusCode.valueOf(response.status()))
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .headers(headers -> response.headers().forEach(headers::set))
                .body(response.body().toString())
                .build();
    }

    @Override
    public Mono<ClientGraphQlResponse> intercept(ClientGraphQlRequest request, Chain chain) {
        assertThat(request.getDocument()).contains("query " + operation + "(");
        cursors.add(Objects.toString(request.getVariables().get("after"), "<start>"));
        return chain.next(request)
                .doOnNext(response -> GraphQlResponseStubValidator.assertVendorCouldReturn(
                        vendor, operation, root, response.field(root).getValue()));
    }

    public void verifyRequests(String... expectedCursors) {
        assertThat(requests).as("HTTP requests for %s", pages).isEqualTo(pages.size());
        assertThat(cursors).containsExactly(expectedCursors);
    }
}
