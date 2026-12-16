package de.tum.cit.aet.hephaestus.core.auth.spi;

import java.util.List;

public interface AccountMembershipWorkspaces {
    /** Every workspace where the account has a membership, also one that it left. */
    List<Long> membershipWorkspaceIds(long accountId);
}
