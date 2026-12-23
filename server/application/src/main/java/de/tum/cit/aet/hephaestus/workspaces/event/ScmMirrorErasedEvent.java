package de.tum.cit.aet.hephaestus.workspaces.event;

/**
 * Signals that a workspace's mirrored SCM data (repositories, issues, pull requests, reviews,
 * comments, discussions, labels, milestones, collaborators, teams and memberships) is being
 * <b>irreversibly erased</b> — the disconnect/purge erase trigger, not the upstream-drift
 * tombstone sweep. Published <b>synchronously and inside the erasing transaction</b> by
 * {@code workspace.ScmWorkspaceContentEraser} <em>before</em> the SCM rows are dropped, so
 * listeners that copied SCM data can erase the copies while the artifacts they point at still
 * exist. The practice results are not among them: Reviews erases them through {@code
 * ConnectionDataErasure} when a connection ends, and through its own purge.
 *
 * <p>Lives in {@code workspaces.event} because the Mentor listens too, and Work may not depend on the Mentor. This
 * mirrors {@code WorkspacesInitializedEvent} and the in-transaction {@code RepositoryAboutToBeDeletedEvent} pattern.
 *
 * <p>Listeners must be plain {@code @EventListener}s (synchronous, joining the publisher's
 * transaction) and must be idempotent — the erase is re-runnable by design.
 *
 * @param workspaceId the tenant whose SCM mirror is being erased
 */
public record ScmMirrorErasedEvent(long workspaceId) {}
