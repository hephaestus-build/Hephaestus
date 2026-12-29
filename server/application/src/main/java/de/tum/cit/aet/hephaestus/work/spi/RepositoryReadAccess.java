package de.tum.cit.aet.hephaestus.work.spi;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Who may read a monitored repository on its provider, as far as the stored copy proves it: the one home of that rule
 * (ADR 0093 decision 1). Activity and the mentor's context both ask here.
 *
 * <p>Access is confirmed when the provider recently confirmed the repository public, or when a recent complete listing
 * names the account's link to that provider: for a private repository the workspace's own listing of its readers, for
 * any other the list of collaborators with a role that reads code. Any other repository is unknown. It never counts as
 * lost: an internal repository and a newer grant have readers that no listing names.
 */
public interface RepositoryReadAccess {
    /**
     * The repositories among {@code repositoryIds} that the workspace monitors and that every account may read. An
     * account without a link to a repository's provider leaves out every repository of it that is not public.
     *
     * @param accountIds read only when a repository is not public
     */
    Set<Long> confirmedForAll(long workspaceId, Collection<Long> repositoryIds, Supplier<List<Long>> accountIds);

    /** Provider ids with at least one monitored repository that the account may read. */
    Set<Long> confirmedProviders(long workspaceId, long accountId);

    /** The workspace's monitored repositories that the account may read. */
    Set<Long> confirmedFor(long workspaceId, long accountId);
}
