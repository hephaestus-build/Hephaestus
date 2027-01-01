package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import java.util.List;
import java.util.Optional;

/** Reads who can open the projects that a workspace selected, for a code host where a workspace can select them. */
public interface SelectedProjectMembers {
    IntegrationKind kind();

    /**
     * Asks the provider now and changes nothing. Call it for the connection that {@code WorkReadTarget} names. Empty when
     * the provider did not say who has access.
     */
    Optional<List<PersonIdentity>> listed(long workspaceId);
}
