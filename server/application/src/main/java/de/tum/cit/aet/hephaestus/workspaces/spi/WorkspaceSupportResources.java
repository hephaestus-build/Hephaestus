package de.tum.cit.aet.hephaestus.workspaces.spi;

import java.util.Optional;

/** Where the people of a workspace find human help, in the words of its admin or of the instance admin. */
public interface WorkspaceSupportResources {
    /** The workspace's own text, or else the instance's; empty when neither is set. Plain text, shown verbatim. */
    Optional<String> effectiveText(long workspaceId);
}
