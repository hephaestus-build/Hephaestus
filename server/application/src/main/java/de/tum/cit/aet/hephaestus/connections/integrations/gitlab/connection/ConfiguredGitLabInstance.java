package de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection;

import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * The GitLab instance a workspace can be created on: the operator's default one, which GitLab sync reads every
 * project, member and event from. A request naming another instance is refused before its token is sent or
 * stored.
 */
@Component
public class ConfiguredGitLabInstance {

    private final GitLabInstanceProperties settings;
    private final boolean turnedOn;

    public ConfiguredGitLabInstance(
            GitLabInstanceProperties settings,
            @Value("${hephaestus.integration.gitlab.enabled:false}") boolean turnedOn) {
        this.settings = settings;
        this.turnedOn = turnedOn;
    }

    /** The origin, so that the page can compare it with the address of a login provider. Empty while GitLab is off. */
    Optional<String> setupUrl() {
        return address().map(url -> ScmOrigin.of(url).orElse(url));
    }

    /**
     * The address as the operator configured it, when {@code serverUrl} is blank or names it. Refuses another server
     * before a token is sent there.
     */
    public String require(@Nullable String serverUrl) {
        String instance = configured()
                .orElseThrow(() ->
                        new ResponseStatusException(HttpStatus.FORBIDDEN, "GitLab workspace creation is not enabled."));
        if (serverUrl == null || serverUrl.isBlank()) {
            return instance;
        }
        Optional<String> requested = ScmOrigin.serverUrl(serverUrl);
        if (requested.isEmpty() || !requested.equals(ScmOrigin.serverUrl(instance))) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT, "Use the configured GitLab server address " + instance + ".");
        }
        return instance;
    }

    /** Whether a workspace can use GitLab on this instance now. */
    public boolean isConfigured() {
        return configured().isPresent();
    }

    private Optional<String> configured() {
        return address().filter(url -> ScmOrigin.serverUrl(url).isPresent());
    }

    private Optional<String> address() {
        return turnedOn ? Optional.of(settings.defaultServerUrl()) : Optional.empty();
    }
}
