package de.tum.cit.aet.hephaestus.accounts.signin.provider;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import de.tum.cit.aet.hephaestus.platform.security.http.WebClientConnectors;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The instance's Figma app, through which a person signs in or links an account (ADR 0186). The operator fixes its
 * endpoints and scopes. Of the profile, Hephaestus reads only the subject and a name to confirm the link.
 */
@Component
@ConditionalOnServerRole
public class FigmaApp {
    public static final String REGISTRATION_ID = "figma";

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private final Environment environment;
    private final String base;
    private final WebClient client;

    public FigmaApp(WebClient.Builder builder, FigmaAppProperties properties, Environment environment) {
        this.environment = environment;
        this.base = properties.origin(environment);
        this.client = builder.baseUrl(base)
                .clientConnector(WebClientConnectors.systemDns())
                .build();
    }

    public record Registration(
            String id, String origin, String scopes, String authorizationUri, String tokenUri, String userInfoUri) {
        public boolean accepts(String registrationId, String baseUrl, String requestedScopes) {
            return !origin.isEmpty()
                    && id.equals(registrationId)
                    && ServerAddress.same(origin, baseUrl)
                    && scopes.equals(requestedScopes);
        }
    }

    public record Profile(String id, String confirmation) {
        @Override
        public String toString() {
            return "Linked profile";
        }
    }

    public Registration registration(@Nullable String consentOrigin) {
        String origin = consentOrigin == null
                ? ""
                : FigmaAppProperties.origin(
                        consentOrigin, environment, "hephaestus.auth.login-providers.figma.base-url");
        return new Registration(
                REGISTRATION_ID,
                origin,
                "current_user:read file_content:read file_versions:read",
                origin + "/oauth",
                base + "/v1/oauth/token",
                base + "/v1/me");
    }

    /** The person that {@code accessToken} belongs to, or nothing if Figma gives no usable answer. */
    public Optional<Profile> profile(String accessToken) {
        return client.get()
                .uri("/v1/me")
                .headers(headers -> headers.setBearerAuth(accessToken))
                .exchangeToMono(response ->
                        response.statusCode().value() == 200 ? response.bodyToMono(byte[].class) : Mono.empty())
                .timeout(WebClientConnectors.CONNECT_TIMEOUT.plus(WebClientConnectors.READ_TIMEOUT))
                .onErrorComplete()
                .blockOptional()
                .flatMap(FigmaApp::read);
    }

    private static Optional<Profile> read(byte[] body) {
        JsonNode user;
        try {
            user = JSON.readTree(body);
        } catch (JacksonException malformed) {
            return Optional.empty();
        }
        var id = user.path("id");
        var handle = user.path("handle");
        if (!id.isString() || id.asString().isBlank() || id.asString().length() > 255) return Optional.empty();
        if (user.hasNonNull("handle") && !handle.isString()) return Optional.empty();
        String name = handle.isString() && !handle.asString().isBlank() ? handle.asString() : "Figma account";
        return Optional.of(new Profile(id.asString(), name));
    }
}
