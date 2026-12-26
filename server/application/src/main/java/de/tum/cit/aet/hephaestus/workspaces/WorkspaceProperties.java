package de.tum.cit.aet.hephaestus.workspaces;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param creationPolicy who creates workspaces. Under {@code ADMIN_ONLY}, instance admins
 *     create them, and a GitHub App installation waits until an instance admin adopts it. Under {@code SELF_SERVICE},
 *     every signed-in user can create one, and each GitHub App installation creates its own.
 */
@ConfigurationProperties(prefix = "hephaestus.workspace")
public record WorkspaceProperties(
        @DefaultValue("ADMIN_ONLY") CreationPolicy creationPolicy) {
    /**
     * Who may create workspaces, through {@code POST /workspaces} or a GitHub App installation. This is the actor
     * gate; per-provider availability (e.g. the GitLab feature flag) is orthogonal.
     */
    public enum CreationPolicy {
        ADMIN_ONLY,
        SELF_SERVICE,
    }
}
