package de.tum.cit.aet.hephaestus.connections.provider.github.client;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The token of this server for public data of GitHub. No workspace and no person gave it.
 *
 * @param authToken Use a personal access token or fine-grained token to read this application's contributor list from GitHub.
 */
@ConfigurationProperties(prefix = "hephaestus.contributors.github")
public record PublicDataProperties(@Nullable String authToken) {
    @Override
    public String toString() {
        return "PublicDataProperties[authToken=***]";
    }
}
