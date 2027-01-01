package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.util.List;

/** Runs the same provider cleanup and purge guards as an owner's deletion. */
public interface OrganizationWorkspacePurge {
    List<Long> remaining();

    boolean eraseForOrganization(long workspaceId);
}
