package de.tum.cit.aet.hephaestus.work.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
    enum Feature {
        ISSUES,
        CHANGES,
        FILES;

        public static final Set<Feature> ALL = Set.of(values());
    }

    record Source(long connectionId, long repositoryId) {}

    /** The kinds that the account may read on each import. An absent import permits nothing. */
    Map<Source, Set<Feature>> features(long workspaceId, long accountId);

    /**
     * Whether the account may read all of {@code required} in the repository. Several connections of a workspace can read
     * one repository, and one of them that gives the account all of it is enough.
     */
    static boolean permits(Map<Source, Set<Feature>> features, long repositoryId, Set<Feature> required) {
        return features.entrySet().stream()
                .anyMatch(row -> row.getKey().repositoryId() == repositoryId
                        && row.getValue().containsAll(required));
    }

    Optional<Grant> proof(
            long workspaceId, long connectionId, long repositoryId, long accountId, Set<Feature> required);

    record Grant(Instant expiresAt, String dependency) {}

    /** A single reader's current proof for this import. Recheck it before opening retained evidence. */
    Optional<Grant> proof(long workspaceId, long connectionId, long repositoryId, long accountId);

    /**
     * The repositories among {@code repositoryIds} that the workspace monitors and where every account may read at least one common feature. An
     * account without a link to a repository's provider leaves out every repository of it that is not public.
     *
     * @param accountIds read only when a repository is not public
     */
    Set<Long> confirmedForAll(long workspaceId, Collection<Long> repositoryIds, Supplier<List<Long>> accountIds);

    /** Monitor IDs on the named connection where all of these accounts may read a common feature. */
    Set<Long> confirmedMonitors(long workspaceId, long connectionId, Supplier<List<Long>> accountIds);

    /** The workspace's monitored repositories that the account may read. */
    Set<Long> confirmedFor(long workspaceId, long accountId);
}
