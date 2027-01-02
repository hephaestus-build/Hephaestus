package de.tum.cit.aet.hephaestus.organizations.workspaces.authority.spi;

import de.tum.cit.aet.hephaestus.accounts.account.authority.AuthorizationStamp;
import de.tum.cit.aet.hephaestus.accounts.account.authority.spi.Hold;
import java.util.OptionalLong;

/**
 * The current authorization generations. Only an authority narrowing raises one (ADR 0134 decision 2): a narrowed
 * membership, or the workspace leaving active. The workspace module owns the workspace's generation.
 */
public interface AuthorityGenerations {

    /** The workspace's authorization generation; empty when the workspace no longer exists. */
    OptionalLong workspace(long workspaceId);

    /**
     * The workspace's generation while the workspace is active and the account is a current member, with the workspace
     * row share-locked until the caller's transaction ends. Every narrowing raises the generation on that row, so it
     * commits after the caller. Missing otherwise. The lock does not wait: {@link Hold.Busy} while a writer holds the
     * row. MANDATORY.
     */
    Hold<Long> holdMember(long workspaceId, long accountId);

    /**
     * The stamp of a run that is queued now. It records the generation, and nothing compares it: a run in a workspace
     * asks {@link de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members} for the person whom it serves.
     */
    default AuthorizationStamp stamp(long workspaceId) {
        return new AuthorizationStamp(workspace(workspaceId)
                .orElseThrow(() -> new IllegalStateException("Work belongs to a workspace that exists")));
    }
}
