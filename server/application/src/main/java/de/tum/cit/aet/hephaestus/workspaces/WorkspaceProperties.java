package de.tum.cit.aet.hephaestus.workspaces;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Who can create a workspace through the workspace API. */
@ConfigurationProperties(prefix = "hephaestus.workspace")
public record WorkspaceProperties(
        @DefaultValue("ADMIN_ONLY") CreationPolicy creationPolicy) {
    public enum CreationPolicy {
        ADMIN_ONLY,
        SELF_SERVICE,
    }
}
