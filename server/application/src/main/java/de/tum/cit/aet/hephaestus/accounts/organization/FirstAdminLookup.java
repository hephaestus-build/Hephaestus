package de.tum.cit.aet.hephaestus.accounts.organization;

import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProvider.ProviderType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import java.net.URI;
import java.time.Duration;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@Component
@ConditionalOnServerRole
class FirstAdminLookup {
    private final ScmServerEndpointPolicy servers;
    private final WebClient http;

    FirstAdminLookup(ScmServerEndpointPolicy servers, WebClient.Builder clients) {
        this.servers = servers;
        this.http = clients.clone().clientConnector(servers.connector()).build();
    }

    record FirstAdminCandidateDTO(
            @NonNull String subject,
            @NonNull String username,
            @Nullable String name,
            @Nullable String avatarUrl) {}

    FirstAdminCandidateDTO lookup(ProviderType type, String baseUrl, String username) {
        String base = baseUrl.strip().replaceAll("/+$", "");
        servers.validate(base);
        var uri = endpoint(type, base, username);
        JsonNode response;
        try {
            response = http.get()
                    .uri(uri)
                    .retrieve()
                    .bodyToMono(JsonNode.class)
                    .timeout(Duration.ofSeconds(5))
                    .block();
        } catch (WebClientResponseException.NotFound missing) {
            throw missingUser(missing);
        } catch (RuntimeException failure) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "We could not read this account. Check the server address and try again.",
                    failure);
        }
        if (response == null) throw missingUser(null);
        if (type == ProviderType.GITLAB) {
            if (!response.isArray() || response.size() != 1) throw missingUser(null);
            response = response.path(0);
        }
        var id = response.path("id");
        var login = response.path(type == ProviderType.GITHUB ? "login" : "username")
                .asString("");
        if (!id.isIntegralNumber()
                || !id.canConvertToLong()
                || id.longValue() <= 0
                || !username.equalsIgnoreCase(login)) throw missingUser(null);
        String name = response.path("name").asString("");
        return new FirstAdminCandidateDTO(
                Long.toString(id.longValue()),
                login,
                name.isBlank() ? null : name,
                avatar(response.path("avatar_url").asString("")));
    }

    static URI endpoint(ProviderType type, String base, String username) {
        if (!username.matches("[a-zA-Z0-9_][a-zA-Z0-9_.-]{0,254}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a username without the server address.");
        return switch (type) {
            case GITHUB ->
                URI.create((base.equals("https://github.com") ? "https://api.github.com" : base + "/api/v3") + "/users/"
                        + username);
            case GITLAB -> URI.create(base + "/api/v4/users?username=" + username);
            default ->
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "Enter the subject from the sign-in provider.");
        };
    }

    private static @Nullable String avatar(String value) {
        try {
            var url = URI.create(value);
            return "https".equals(url.getScheme()) && url.getHost() != null && url.getUserInfo() == null ? value : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static ResponseStatusException missingUser(@Nullable Throwable cause) {
        return new ResponseStatusException(
                HttpStatus.NOT_FOUND, "We could not find this username on that server.", cause);
    }
}
