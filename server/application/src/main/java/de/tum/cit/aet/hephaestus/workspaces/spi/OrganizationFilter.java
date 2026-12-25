package de.tum.cit.aet.hephaestus.workspaces.spi;

import org.jspecify.annotations.Nullable;

/** The organizations that this instance syncs. Without a list, it syncs every organization. */
public interface OrganizationFilter {
    /** Whether the instance syncs the organization or group of this login, in any letter case. */
    boolean allows(@Nullable String login);

    /** Whether the instance has a list, so that it does not sync every organization. */
    boolean isSet();
}
