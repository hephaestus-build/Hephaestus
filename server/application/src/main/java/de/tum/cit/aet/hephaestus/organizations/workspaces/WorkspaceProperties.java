package de.tum.cit.aet.hephaestus.organizations.workspaces;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param creationPolicy who creates workspaces. Under {@code ADMIN_ONLY}, only organization admins create them. Under
 *     {@code SELF_SERVICE}, every signed-in user can create one.
 */
@ConfigurationProperties(prefix = "hephaestus.workspace")
public record WorkspaceProperties(
        @DefaultValue("ADMIN_ONLY") CreationPolicy creationPolicy) {
    public enum CreationPolicy {
        ADMIN_ONLY,
        SELF_SERVICE,
    }
}
