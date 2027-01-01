package de.tum.cit.aet.hephaestus.context.integrations.github.connections.client;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import java.io.IOException;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.core.io.Resource;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration properties for GitHub integration.
 *
 * <p>This record consolidates all GitHub-related configuration under the
 * {@code hephaestus.integration.github} prefix. It supports GitHub App authentication
 * and metadata API access.
 *
 * <p>Example configuration:
 * <pre>{@code
 * hephaestus:
 *   integration:
 *     github:
 *       app:
 *         id: 123456
 *         private-key-location: classpath:github-app-private-key.pem
 *         # or inline:
 *         private-key: |
 *           -----BEGIN RSA PRIVATE KEY-----
 *           ...
 *           -----END RSA PRIVATE KEY-----
 * }</pre>
 *
 * @param app GitHub App configuration for installation-based authentication
 */
@Validated
@ConfigurationProperties(prefix = "hephaestus.integration.github")
public record GitHubProperties(@Valid App app) {
    /**
     * Compact constructor ensuring nested records are never null.
     *
     * @param app GitHub App configuration (defaults to empty App if null)
     */
    public GitHubProperties {
        if (app == null) {
            app = new App(0, null, null, null, null, null);
        }
    }

    /**
     * GitHub App configuration.
     *
     * <p>Supports two methods of providing the private key:
     * <ul>
     *   <li>{@code privateKeyLocation} - a Spring {@link Resource} supporting
     *       {@code classpath:} and {@code file:} URLs</li>
     *   <li>{@code privateKey} - the PEM-encoded private key as a string</li>
     * </ul>
     *
     * <p>If both are provided, {@code privateKeyLocation} takes precedence.
     *
     * @param id                 ID of the GitHub App. The value 0 turns GitHub App mode off. Must not be negative.
     * @param privateKey         PEM-encoded private key of the GitHub App, as an inline value.
     * @param privateKeyLocation Resource location of the private key file of the GitHub App. It takes precedence over
     *                           the inline key.
     * @param installationUrl    URL where users install the GitHub App, such as
     *                           https://github.com/apps/my-app/installations/new.
     * @param clientId           the App's client ID, which exchanges the code GitHub returns when an installation
     *                           requests user authorization
     * @param clientSecret       The client secret of the GitHub App. Set it together with the client ID.
     */
    public record App(
            @Min(value = 0, message = "GitHub App ID must be non-negative (0 means disabled)") @DefaultValue("0")
            long id,

            @Nullable Resource privateKeyLocation,
            @Nullable String privateKey,
            @Nullable String installationUrl,
            @Nullable String clientId,
            @Nullable String clientSecret) {
        // application.yml binds `${GITHUB_APP_INSTALLATION_URL:}` and its siblings, so an install that configured
        // nothing arrives as "" rather than null — treat blank as absent, or offeredInstallationUrl
        // offers a wizard option whose link is the empty string.
        public App {
            installationUrl = blankToNull(installationUrl);
            clientId = blankToNull(clientId);
            clientSecret = blankToNull(clientSecret);
        }

        /** An installation needs both values to verify the account that authorized it. */
        public boolean hasUserAuthorization() {
            return clientId != null && clientSecret != null;
        }

        /** The page that installs the App. Empty unless the App can also sync and verify the account that authorized it. */
        public Optional<String> offeredInstallationUrl() {
            return id > 0 && hasSigningKey() && hasUserAuthorization()
                    ? Optional.ofNullable(installationUrl)
                    : Optional.empty();
        }

        /** The App signs its token requests with this key. Without it, an installation cannot sync. */
        public boolean hasSigningKey() {
            if (privateKey != null && !privateKey.isBlank()) {
                return true;
            }
            try {
                return privateKeyLocation != null
                        && privateKeyLocation.exists()
                        && privateKeyLocation.contentLength() > 0;
            } catch (IOException _) {
                return false;
            }
        }

        @Override
        public String toString() {
            return "App[id=" + id + ", privateKey=***, installationUrl=" + installationUrl + ", clientId=" + clientId
                    + ", clientSecret=***]";
        }

        private static @Nullable String blankToNull(@Nullable String value) {
            return value == null || value.isBlank() ? null : value;
        }
    }
}
