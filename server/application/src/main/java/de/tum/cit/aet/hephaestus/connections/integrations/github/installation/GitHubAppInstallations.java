package de.tum.cit.aet.hephaestus.connections.integrations.github.installation;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import de.tum.cit.aet.hephaestus.connections.integrations.github.AppInstallations;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.integrations.github.client.GitHubAppCalls;
import de.tum.cit.aet.hephaestus.connections.integrations.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.platform.http.WebClientConnectors;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** Asks GitHub about the App with the App's own JWT, which no other module gets. */
@Component
@ConditionalOnServerRole
public class GitHubAppInstallations implements AppInstallations {

    private static final int PAGE_SIZE = 100;

    private final GitHubAppTokenService installations;
    private final GitHubAppCalls app;
    private final GitHubInstallations records;

    public GitHubAppInstallations(
            GitHubAppTokenService installations, GitHubAppCalls app, GitHubInstallations records) {
        this.installations = installations;
        this.app = app;
        this.records = records;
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
            installations.installation(installationId);
            return true;
        } catch (InstallationNotFoundException e) {
            return false;
        }
    }

    @Override
    public boolean existsOnAccount(long accountId) {
        return installations.installedOnAccount(accountId);
    }

    @Override
    public boolean existsOnReopeningPerson(long workspaceId) {
        return records.findReopeningPerson(workspaceId)
                .filter(this::existsOnAccount)
                .isPresent();
    }

    private <T> T get(Class<T> type, String uri, Object... variables) {
        T answer =
                app.read(WebClientConnectors.READ_TIMEOUT, type, uri, variables).getBody();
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
