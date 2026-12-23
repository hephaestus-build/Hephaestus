package de.tum.cit.aet.hephaestus.workspaces.authority.spi;

import de.tum.cit.aet.hephaestus.accounts.authority.AuthorizationStamp;
import de.tum.cit.aet.hephaestus.accounts.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusal;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The current authorization generations. Only an authority narrowing raises one (ADR 0134 decision 2): a narrowed
 * membership, or the workspace leaving active. The workspace module owns the workspace's generation. It counts the
 * narrowings of the whole workspace, and each membership keeps the number of its own last one, so {@link #holds} tells
 * whose authority narrowed.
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

    /**
     * Whether work that was requested under {@code stamp} may go on. A person who left the workspace or lost a role
     * there ends only the work that serves them, and a later rejoin does not revive it. The workspace leaving active
     * ends the work of everybody. It reads without a lock: a narrowing that commits after it meets the next check.
     *
     * @param people the accounts that the work serves, read only when something narrowed since the stamp; empty when
     *     the owner of the work cannot name them, and then every narrowing ends the work
     */
    boolean holds(AuthorizationStamp stamp, long workspaceId, Supplier<Optional<Set<Long>>> people);

    /** The refusal for work that {@link #holds} no longer lets go on; empty while it does. */
    default Optional<AuthorityRefusal> check(
            AuthorizationStamp stamp,
            long workspaceId,
            AuthorityBoundary boundary,
            Supplier<Optional<Set<Long>>> people) {
        if (holds(stamp, workspaceId, people)) return Optional.empty();
        return Optional.of(new AuthorityRefusal(boundary, AuthorityRefusal.Reason.WORKSPACE_AUTHORITY_NARROWED));
    }
}
