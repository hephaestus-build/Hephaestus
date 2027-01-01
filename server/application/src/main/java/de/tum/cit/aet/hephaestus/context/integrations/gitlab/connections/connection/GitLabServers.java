package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection;

import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * The GitLab servers that the operator declared. A group connects only at one of them. A request naming another server
 * is refused before its token is sent or stored.
 */
@Component
public class GitLabServers {

    private final GitLabInstanceProperties settings;
    private final boolean turnedOn;

    public GitLabServers(
            GitLabInstanceProperties settings,
            @Value("${hephaestus.integration.gitlab.enabled:false}") boolean turnedOn) {
        this.settings = settings;
        this.turnedOn = turnedOn;
    }

    /** The origins, so that the page can compare them with the address of a login provider. None while GitLab is off. */
    List<String> setupUrls() {
        return declared().map(url -> ScmOrigin.of(url).orElse(url)).toList();
    }

    /**
     * The declared address that {@code serverUrl} names, or the default one when it is blank. Refuses another server
     * before a token is sent there.
     */
    public String require(@Nullable String serverUrl) {
        requireConfigured();
        if (serverUrl == null || serverUrl.isBlank()) {
            return usable().findFirst().orElseThrow();
        }
        return find(serverUrl)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "Use a configured GitLab server address: " + String.join(", ", usable().toList()) + "."));
    }

    /** The declared address that {@code serverUrl} names. It is what Hephaestus stores and calls. */
    public Optional<String> find(@Nullable String serverUrl) {
        var requested = ScmOrigin.serverUrl(serverUrl);
        if (requested.isEmpty()) return Optional.empty();
        return usable().filter(url -> ScmOrigin.serverUrl(url).equals(requested))
                .findFirst();
    }

    void requireConfigured() {
        if (!isConfigured()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "GitLab workspace creation is not enabled.");
        }
    }

    /** Whether a workspace can use GitLab on this instance now. */
    public boolean isConfigured() {
        return usable().findAny().isPresent();
    }

    private Stream<String> usable() {
        return declared().filter(url -> ScmOrigin.serverUrl(url).isPresent());
    }

    /**
     * The default server comes first, in the spelling of the operator, which its provider row already has. It is blank
     * when the operator left it blank.
     */
    private Stream<String> declared() {
        if (!turnedOn) return Stream.empty();
        return Stream.concat(
                Stream.of(settings.defaultServerUrl()),
                settings.furtherServerUrls().stream()
                        .map(url -> ScmOrigin.of(url).orElse(url)));
    }
}
