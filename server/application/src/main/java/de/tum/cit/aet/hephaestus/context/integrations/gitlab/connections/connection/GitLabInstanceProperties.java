package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection;

import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * The GitLab servers of this deployment. The settings of the sync, which share the prefix, are in Work.
 *
 * @param defaultServerUrl The GitLab server URL for a workspace that names no server of its own.
 * @param furtherServerUrls The other GitLab servers that a workspace can connect a group of, as a comma-separated list of origins.
 */
@Validated
@ConfigurationProperties(prefix = "hephaestus.integration.gitlab")
public record GitLabInstanceProperties(
        @NotNull @DefaultValue("https://gitlab.com") String defaultServerUrl,
        @NotNull @DefaultValue List<String> furtherServerUrls) {

    /** Server URLs are compared by origin, and every request to GitLab refuses a path, so a path stops the start. */
    @AssertTrue(
            message =
                    "hephaestus.integration.gitlab.default-server-url must be the origin of the GitLab instance, without a path")
    private boolean isDefaultServerUrlWithoutPath() {
        // An install with only keyed login providers can leave the default address empty.
        return defaultServerUrl == null
                || defaultServerUrl.isBlank()
                || ScmOrigin.serverUrl(defaultServerUrl).isPresent();
    }

    @AssertTrue(
            message =
                    "hephaestus.integration.gitlab.further-server-urls must name origins without a path, each server once and not the default one")
    private boolean isFurtherServerUrlsDistinctOrigins() {
        if (furtherServerUrls == null) return true;
        var seen = new HashSet<Optional<String>>();
        seen.add(ScmOrigin.serverUrl(defaultServerUrl));
        return furtherServerUrls.stream()
                .map(ScmOrigin::serverUrl)
                .allMatch(origin -> origin.isPresent() && seen.add(origin));
    }
}
