package de.tum.cit.aet.hephaestus.connections.provider.github.credential;

import static de.tum.cit.aet.hephaestus.connections.provider.github.GitHubRestApi.BASE_URL;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import de.tum.cit.aet.hephaestus.connections.provider.github.AppInstallations;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubRestApi;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.platform.http.WebClientConnectors;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** Asks GitHub about the App with the App's own JWT, which no other module gets. */
@Component
@ConditionalOnServerRole
public class GitHubAppInstallations implements AppInstallations {

    private static final int PAGE_SIZE = 100;

    private final GitHubAppTokenService app;
    private final WebClient api;

    public GitHubAppInstallations(
            GitHubAppTokenService app,
            WebClient.Builder webClients,
            @Value("${hephaestus.integration.github.app.api-base-url:" + BASE_URL + "}") String apiBaseUrl) {
        this.app = app;
        this.api = webClients
                .clientConnector(WebClientConnectors.systemDns())
                .baseUrl(StringUtils.trimTrailingCharacter(apiBaseUrl, '/'))
                .defaultHeader(HttpHeaders.ACCEPT, "application/vnd.github+json")
                .defaultHeaders(GitHubRestApi::setVersion)
                .build();
    }

    @Override
    public String appLogin() {
        String slug = get(App.class, "/app").slug();
        if (slug == null) throw incomplete();
        return slug + "[bot]";
    }

    @Override
    public List<Long> ids() {
        var ids = new ArrayList<Long>();
        for (int page = 1; ; page++) {
            Installation[] installations =
                    get(Installation[].class, "/app/installations?per_page={size}&page={page}", PAGE_SIZE, page);
            for (Installation installation : installations) ids.add(installation.requireId());
            if (installations.length < PAGE_SIZE) return List.copyOf(ids);
        }
    }

    @Override
    public Optional<Long> ofRepository(String fullName) {
        String[] name = fullName.split("/", 2);
        if (name.length < 2) throw new IllegalArgumentException("A GitHub repository has an owner and a name.");
        try {
            var installation = get(Installation.class, "/repos/{owner}/{name}/installation", name[0], name[1]);
            return Optional.of(installation.requireId());
        } catch (WebClientResponseException.NotFound e) {
            return Optional.empty();
        }
    }

    @Override
    public boolean exists(long installationId) {
        try {
            app.installation(installationId);
            return true;
        } catch (InstallationNotFoundException e) {
            return false;
        }
    }

    @Override
    public boolean existsOnAccount(long accountId) {
        return app.installedOnAccount(accountId);
    }

    private <T> T get(Class<T> type, String uri, Object... variables) {
        T answer = api.get()
                .uri(uri, variables)
                .headers(headers -> headers.setBearerAuth(app.generateAppJWT()))
                .retrieve()
                .bodyToMono(type)
                .block(WebClientConnectors.READ_TIMEOUT);
        if (answer == null) throw incomplete();
        return answer;
    }

    private static IllegalStateException incomplete() {
        return new IllegalStateException("GitHub returned an incomplete response.");
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record App(@Nullable String slug) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Installation(@Nullable Long id) {
        long requireId() {
            if (id == null || id <= 0) throw incomplete();
            return id;
        }
    }
}
