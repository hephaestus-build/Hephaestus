package de.tum.cit.aet.hephaestus.connections.integrations.github.client;

import de.tum.cit.aet.hephaestus.platform.provider.EgressExempt;
import de.tum.cit.aet.hephaestus.platform.provider.EgressExemption;
import java.time.Duration;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

/**
 * The public account lookup and calls signed by this server's GitHub App. A signed call ends with an
 * {@link IllegalStateException} while the App is not configured. No connection stores the key, so none hears of it
 * when GitHub refuses it.
 */
@Component
@EgressExempt(EgressExemption.TRANSPORT)
public class GitHubAppCalls {
    private final GitHubAppKey key;
    private final GitHubRest rest;
    private final GitHubRest.Calls asApp;

    GitHubAppCalls(GitHubAppKey key, GitHubRest rest) {
        this.key = key;
        this.rest = rest;
        this.asApp = rest.as(
                left -> new GitHubCredential(key.jwt(), GitHubLimits.app(key.appId()), null, null), refused -> {});
    }

    public boolean isConfigured() {
        return key.isConfigured();
    }

    public long appId() {
        return key.appId();
    }

    /** Resolves a public account by its durable ID without sending the App JWT. */
    public <T> ResponseEntity<T> readPublicAccount(Duration longest, Class<T> body, long accountId) {
        return rest.readPublicAccount(longest, body, accountId);
    }

    /** As {@link de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubCalls.Rest#read}. */
    public <T> ResponseEntity<T> read(Duration longest, Class<T> body, String uri, Object... variables) {
        return asApp.read(longest, body, uri, variables);
    }

    /**
     * Sends a write once. The App writes only about itself and its installations, never on the work of a person, so
     * no guard decides about it.
     *
     * @param longest for the answer, once the request leaves
     */
    public <T> ResponseEntity<T> send(
            Duration longest, HttpMethod method, Class<T> body, String uri, Object... variables) {
        return asApp.send(longest, operation -> {}, "github.app", method, null, body, uri, variables);
    }
}
