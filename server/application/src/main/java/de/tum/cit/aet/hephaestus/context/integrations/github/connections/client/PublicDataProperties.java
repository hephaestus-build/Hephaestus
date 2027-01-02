package de.tum.cit.aet.hephaestus.context.integrations.github.connections.client;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The token of this server for public data of GitHub. No workspace and no person gave it.
 *
 * @param token Use a personal access token or fine-grained token to read this application's contributor list from GitHub.
 */
@ConfigurationProperties(prefix = "hephaestus.contributors.github")
public record PublicDataProperties(@Nullable String token) {
    @Override
    public String toString() {
        return "PublicDataProperties[token=***]";
    }
}
