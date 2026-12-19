package de.tum.cit.aet.hephaestus.integration.scm.spi;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Who may read a monitored repository on its provider, as far as the stored copy proves it: the one home of that rule
 * (ADR 0125 decision 11). Activity and the mentor's context both ask here.
 *
 * <p>Access is confirmed when the provider recently confirmed the repository public, or when a recent complete
 * collaborator listing gives the account's link to that provider a role that reads code. Any other repository is
 * unknown. It never counts as lost: an internal repository, a newer grant and an invited group all have readers that the
 * stored listing does not name.
 */
public interface RepositoryReadAccess {
    /**
     * The repositories among {@code repositoryIds} that the workspace monitors and that every account may read. An
     * account without a link to a repository's provider leaves out every repository of it that is not public.
     *
     * @param accountIds read only when a repository is not public
     */
    Set<Long> confirmedForAll(long workspaceId, Collection<Long> repositoryIds, Supplier<List<Long>> accountIds);

    /** The workspace's monitored repositories that the account may read. */
    Set<Long> confirmedFor(long workspaceId, long accountId);
}
