package de.tum.cit.aet.hephaestus.workspaces.spi;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.NonNull;

public interface WorkspaceSummaryQuery {
    Optional<WorkspaceSummary> findById(long workspaceId);

    boolean exists(long workspaceId);

    Optional<Long> findActiveIdBySlug(String slug);

    /** The state as the database holds it now, never as a cached entity holds it. */
    Optional<WorkspaceState> findState(long workspaceId);

    /** Hold the tenant root steady until the caller's transaction ends. */
    Optional<WorkspaceState> findStateForUpdate(long workspaceId);

    /** Lock a team workspace by slug. The caller must check the status because the query also returns purged workspaces. */
    Optional<WorkspaceState> findTeamStateForUpdate(String slug);

    record WorkspaceState(long id, String slug, String status, boolean active) {}

    /** Keyed by id; an unknown id is absent. */
    Map<Long, WorkspaceSummary> findAllByIds(Collection<Long> workspaceIds);

    /** The team workspaces among these ids. A personal space is no instance admin's to configure. */
    Set<Long> findTeamIds(Collection<Long> workspaceIds);

    record WorkspaceSummary(
            long id, @NonNull String slug, @NonNull String displayName) {}
}
