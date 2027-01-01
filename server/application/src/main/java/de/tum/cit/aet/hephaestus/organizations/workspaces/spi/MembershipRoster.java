package de.tum.cit.aet.hephaestus.organizations.workspaces.spi;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import java.util.Map;

public interface MembershipRoster {
    /**
     * Admits each human, with the name to give a new account, and makes them a member of the active workspace. It
     * takes their keys, then the workspace row, then their account rows, in the order of {@code ProviderSyncLocks}
     * (#6803). The account rows follow the map's order, not id order: the people's ownership keys, held exclusive
     * first, order any two writers that share a person. The answer maps each person who is a current member to their
     * account. A refused person, a departed member and an inactive workspace give no entry.
     */
    Map<PersonIdentity, Long> admitMembers(long workspaceId, Map<PersonIdentity, String> humans);
}
