package de.tum.cit.aet.hephaestus.work.scm.common;

import de.tum.cit.aet.hephaestus.connections.provider.ProviderWriteGuard;
import org.springframework.graphql.client.GraphQlClientInterceptor;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.graphql.support.DocumentSource;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

/** Builds every provider GraphQL client. A client sends a mutation only after its {@link ProviderWriteGuard} allows it. */
@Component
public class ProviderGraphQlClientFactory {

    private final MutationGuardInterceptor interceptor = new MutationGuardInterceptor();

    public HttpGraphQlClient create(
            WebClient webClient, DocumentSource documentSource, GraphQlClientInterceptor... responseInterceptors) {
        WebClient guardedWebClient =
                webClient.mutate().filter(interceptor.httpAttemptFilter()).build();
        return HttpGraphQlClient.builder(guardedWebClient)
                .documentSource(documentSource)
                .interceptor(interceptor)
                .interceptor(responseInterceptors)
                .build();
    }

    /** The client that may also write. A mutation asks {@code guard} just before it leaves, and leaves at most once. */
    public HttpGraphQlClient withWriteGuard(HttpGraphQlClient client, ProviderWriteGuard guard) {
        return withAttribute(client, MutationGuardInterceptor.WRITE_GUARD_ATTRIBUTE, guard);
    }

    public HttpGraphQlClient withBearerToken(HttpGraphQlClient baseClient, String token) {
        return baseClient
                .mutate()
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .build();
    }

    public HttpGraphQlClient withBearerToken(HttpGraphQlClient baseClient, String url, String token) {
        return baseClient
                .mutate()
                .url(url)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .build();
    }

    /** The client with one more request attribute, such as the exchange that records each response's headers. */
    public HttpGraphQlClient withAttribute(HttpGraphQlClient client, String attributeName, Object attributeValue) {
        return client.mutate()
                .webClient(
                        builder -> builder.defaultRequest(request -> request.attribute(attributeName, attributeValue)))
                .build();
    }

    public HttpGraphQlClient withBearerTokenAndAttribute(
            HttpGraphQlClient baseClient, String token, String attributeName, Object attributeValue) {
        return baseClient
                .mutate()
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .webClient(
                        builder -> builder.defaultRequest(request -> request.attribute(attributeName, attributeValue)))
                .build();
    }

    public HttpGraphQlClient withBearerTokenAndAttribute(
            HttpGraphQlClient baseClient,
            String url,
            String token,
            String attributeName,
            Object attributeValue,
            GraphQlClientInterceptor... responseInterceptors) {
        return baseClient
                .mutate()
                .url(url)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .webClient(
                        builder -> builder.defaultRequest(request -> request.attribute(attributeName, attributeValue)))
                .interceptor(responseInterceptors)
                .build();
    }
}
