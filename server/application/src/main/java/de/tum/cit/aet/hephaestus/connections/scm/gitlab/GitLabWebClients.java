package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import org.springframework.modulith.NamedInterface;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * The builder of every GitLab API client. The server URL comes from configuration and DNS, and each call carries a
 * token, so each client checks the address that it connects to, not only the URL that it was given.
 */
@FunctionalInterface
@NamedInterface(name = "api", propagate = false)
public interface GitLabWebClients {
    /** Local request metadata for rate limits and credential health. No HTTP header carries this value. */
    String SCOPE_ID_ATTRIBUTE = "hephaestus.integration.gitlab.scopeId";

    WebClient.Builder builder();

    /** API paths start with a slash. A configured server can already end with one. */
    static String serverUrlOf(String configured) {
        return configured.endsWith("/") ? configured.substring(0, configured.length() - 1) : configured;
    }
}
