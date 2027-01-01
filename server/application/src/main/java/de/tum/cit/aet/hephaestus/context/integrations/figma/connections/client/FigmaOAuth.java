package de.tum.cit.aet.hephaestus.context.integrations.figma.connections.client;

import de.tum.cit.aet.hephaestus.accounts.identities.apps.WorkspaceApps.Registration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.OAuthToken;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Failure;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Reason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.http.WebClientConnectors;
import java.net.URI;
import java.time.Clock;
import java.util.Optional;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

@Component
@ConditionalOnServerRole
public final class FigmaOAuth {
    private final WebClient api;
    private final Clock clock;

    FigmaOAuth(WebClient.Builder builder, Clock clock) {
        this.clock = clock;
        this.api = builder.clone()
                .baseUrl("https://api.figma.com")
                .clientConnector(WebClientConnectors.systemDns())
                .codecs(c -> c.defaultCodecs().maxInMemorySize(64 * 1024))
                .build();
    }

    public URI authorize(Registration app, String redirect, String scopes, String state) {
        return UriComponentsBuilder.fromUri(FigmaApi.ORIGIN)
                .path("/oauth")
                .queryParam("client_id", "{client}")
                .queryParam("redirect_uri", "{redirect}")
                .queryParam("scope", "{scope}")
                .queryParam("state", "{state}")
                .queryParam("response_type", "code")
                .encode()
                .buildAndExpand(app.clientId(), redirect, scopes, state)
                .toUri();
    }

    public boolean canRead(OAuthToken grant, String key) {
        var file = request(api.get()
                        .uri("/v1/files/{key}/meta", FigmaApi.key(key))
                        .headers(h -> h.setBearerAuth(grant.accessToken())))
                .path("file");
        return file.path("version").isString()
                && !file.path("version").asString("").isBlank();
    }

    public OAuthToken exchange(Registration app, String redirect, String code) {
        return token(
                app,
                "/v1/oauth/token",
                BodyInserters.fromFormData("grant_type", "authorization_code")
                        .with("redirect_uri", redirect)
                        .with("code", code),
                Optional.empty());
    }

    public OAuthToken refresh(Registration app, OAuthToken previous) {
        if (!app.appId().equals(previous.appId())) throw new Failure(Reason.REFUSED);
        return token(
                app,
                "/v1/oauth/refresh",
                BodyInserters.fromFormData("refresh_token", previous.refreshToken()),
                Optional.of(previous.refreshToken()));
    }

    private OAuthToken token(
            Registration app, String endpoint, BodyInserters.FormInserter<String> form, Optional<String> previous) {
        var start = clock.instant();
        var result = request(api.post()
                .uri(endpoint)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .headers(h -> h.setBasicAuth(app.clientId(), app.clientSecret()))
                .body(form));
        var lifetime = result.path("expires_in");
        if (!lifetime.isIntegralNumber()
                || !lifetime.canConvertToInt()
                || lifetime.asInt() <= 0
                || !"bearer".equalsIgnoreCase(required(result, "token_type"))) throw new Failure(Reason.UNAVAILABLE);
        String refresh = result.has("refresh_token")
                ? required(result, "refresh_token")
                : previous.orElseThrow(() -> new Failure(Reason.UNAVAILABLE));
        return new OAuthToken(
                app.appId(), required(result, "access_token"), refresh, start.plusSeconds(lifetime.asInt()));
    }

    public record User(String id, String handle) {}

    public User me(OAuthToken token) {
        var result = request(api.get().uri("/v1/me").headers(h -> h.setBearerAuth(token.accessToken())));
        return new User(required(result, "id"), required(result, "handle"));
    }

    private static String required(JsonNode object, String field) {
        var value = object.path(field);
        if (!value.isString() || value.asString().isBlank()) throw new Failure(Reason.UNAVAILABLE);
        return value.asString();
    }

    private static JsonNode request(WebClient.RequestHeadersSpec<?> request) {
        try {
            return request.exchangeToMono(response -> {
                        if (response.statusCode().is2xxSuccessful()) return response.bodyToMono(JsonNode.class);
                        return Mono.<JsonNode>error(new Failure(
                                switch (response.statusCode().value()) {
                                    case 400, 401, 403 -> Reason.REFUSED;
                                    case 404 -> Reason.MISSING;
                                    default -> Reason.UNAVAILABLE;
                                }));
                    })
                    .blockOptional(WebClientConnectors.CONNECT_TIMEOUT.plus(WebClientConnectors.READ_TIMEOUT))
                    .orElseThrow(() -> new Failure(Reason.UNAVAILABLE));
        } catch (Failure failed) {
            throw failed;
        } catch (RuntimeException _) {
            throw new Failure(Reason.UNAVAILABLE);
        }
    }
}
