package de.tum.cit.aet.hephaestus.workspaces.authority.spi;

import de.tum.cit.aet.hephaestus.accounts.authority.AuthorizationStamp;
import de.tum.cit.aet.hephaestus.accounts.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusal;
import java.util.Optional;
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
     * The stamp for work requested now. Take it before the authority check that it covers, in the same transaction: a
     * narrowing that commits in between then makes the stamp stale, so the work is refused at its next boundary.
     */
    default AuthorizationStamp stamp(long workspaceId) {
        return new AuthorizationStamp(workspace(workspaceId)
                .orElseThrow(() -> new IllegalStateException("Work belongs to a workspace that exists")));
    }

    /** The refusal for work that carries {@code stamp} at {@code boundary}; empty while its authority holds. */
    default Optional<AuthorityRefusal> check(AuthorizationStamp stamp, long workspaceId, AuthorityBoundary boundary) {
        OptionalLong current = workspace(workspaceId);
        Long requested = stamp.workspace();
        if (current.isPresent() && requested != null && current.getAsLong() == requested) return Optional.empty();
        return Optional.of(new AuthorityRefusal(boundary, AuthorityRefusal.Reason.WORKSPACE_AUTHORITY_NARROWED));
    }
}
