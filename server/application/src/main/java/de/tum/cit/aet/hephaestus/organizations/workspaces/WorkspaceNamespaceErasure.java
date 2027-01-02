package de.tum.cit.aet.hephaestus.organizations.workspaces;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The workspace side of a person erasure of a personal workspace's provider namespace (#6172): the workspace row's
 * lock, its pending mark, and the replacement of its namespace. The person-data store decides when; this class owns the
 * rows. It writes through the managed entity: inside a purge that is the purge's own instance, whose save would
 * otherwise write its earlier values back over a SQL update once a bulk query has detached it.
 */
@Component
@RequiredArgsConstructor
public class WorkspaceNamespaceErasure {
    private final WorkspaceRepository workspaces;
    private final WorkspaceSlugReservationRepository reservations;
    private final WorkspaceSlugService slugs;

    /** A workspace as its namespace erasure reads it, under the row lock. */
    public record State(long id, boolean purged, boolean personal, String login, String slug, boolean erased) {}

    /** The workspaces whose namespace is this login of a person, in any status and without a lock. */
    public List<Long> findPersonal(String login) {
        return workspaces.findPersonalIdsByAccountLogin(login);
    }

    /** Whether the workspace exists, in any status, and its namespace is a person's. Without a lock. */
    @Transactional(readOnly = true)
    public boolean isPersonal(long workspaceId) {
        return workspaces
                .findById(workspaceId)
                .filter(workspace -> workspace.getAccountType() == AccountType.USER)
                .isPresent();
    }

    /** Locks the workspace row for the caller's transaction. Empty when the workspace is gone. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<State> lock(long workspaceId) {
        return workspaces
                .findByIdForUpdate(workspaceId)
                .filter(workspace -> workspace.getAccountLogin() != null)
                .map(workspace -> new State(
                        workspaceId,
                        workspace.getStatus() == Workspace.WorkspaceStatus.PURGED,
                        workspace.getAccountType() == AccountType.USER,
                        Objects.requireNonNull(workspace.getAccountLogin()),
                        workspace.getWorkspaceSlug(),
                        workspace.getNamespaceErasedAt() != null));
    }

    /** Marks a live workspace whose purge erases its namespace, keeping the first mark. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void markPending(long workspaceId) {
        workspaces.findByIdForUpdate(workspaceId).ifPresent(workspace -> {
            if (workspace.getNamespaceErasurePendingAt() == null) workspace.setNamespaceErasurePendingAt(Instant.now());
        });
    }

    /**
     * Replaces the namespace with {@code erasedSlug} and marks it erased. The slug trigger reserves the erased slug. The
     * old slug and the slug that the login names, which an earlier slug may have been, keep their reservations as
     * keyed tokens, unless another workspace uses that slug now: then it is that workspace's name.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void replace(State state, String erasedSlug, String displayName) {
        Workspace workspace = workspaces.findByIdForUpdate(state.id()).orElseThrow();
        workspace.setAccountLogin(erasedSlug);
        workspace.setWorkspaceSlug(erasedSlug);
        workspace.setDisplayName(displayName);
        workspace.setNamespaceErasedAt(Instant.now());
        workspace.setNamespaceErasurePendingAt(null);
        // The slug trigger reserves the erased slug on this flush, before the old reservations move.
        workspaces.flush();
        for (String reserved : new LinkedHashSet<>(List.of(state.slug(), slugs.label(state.login())))) {
            // The workspace's own slug is the erased one by now, so a current slug is another workspace's.
            if (slugs.isCurrentSlug(reserved) || !reservations.existsByIdSlug(reserved)) continue;
            slugs.retire(reserved);
        }
    }
}
