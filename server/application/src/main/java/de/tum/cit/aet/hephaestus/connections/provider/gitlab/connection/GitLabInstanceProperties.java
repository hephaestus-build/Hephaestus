package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabInstance;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * The GitLab instance of this deployment. The settings of the sync, which share the prefix, are in Work.
 *
 * @param defaultServerUrl The GitLab server URL for a workspace that names no server of its own.
 */
@Validated
@ConfigurationProperties(prefix = "hephaestus.integration.gitlab")
public record GitLabInstanceProperties(
        @NotNull @DefaultValue("https://gitlab.com") String defaultServerUrl) implements GitLabInstance {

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
}
