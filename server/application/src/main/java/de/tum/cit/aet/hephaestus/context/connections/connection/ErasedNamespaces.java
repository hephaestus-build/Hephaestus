package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceNamespaceErasure;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceSlugService;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AdminAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Erases the provider namespace of a person's purged personal workspace (#6172): its login, slug and display name give
 * way to {@code erased-<id>}, and the selected connections lose the login and the provider's ID of the account. The
 * installation step erases a workspace that is already purged. For one that is still live it records the selected
 * connections, and the purge of the workspace erases them ({@link ErasedNamespacePurgeContributor}). The workspace
 * records when its namespace was erased, so neither path renames it twice.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class ErasedNamespaces {
    static final String ERASED_DISPLAY_NAME = "Erased workspace";
    static final String ERASED_CONNECTION_NAME = "Erased connection";
    private static final int CANDIDATES = 50;
    private static final int RANDOM_CANDIDATES = 10;

    private final NamespaceErasureConnectionRepository pending;
    private final WorkspaceNamespaceErasure workspaces;
    private final ConnectionRepository connections;
    private final IntegrationCatalog tools;
    private final List<GroupConnections> groups;
    private final WorkspaceSlugService slugs;
    private final AuditLog audit;
    private final PrivacyJournal journal;
    private final OwnerScope owners;

    /** Locks the workspace rows that {@link #eraseSelected} locks, in id order, without erasing anything. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdWorkspaces(Collection<Long> workspaceIds) {
        workspaceIds.stream().sorted().distinct().forEach(workspaces::lock);
    }

    /**
     * The installation step, in its store transaction, after the request lock: each workspace in id order, locked and
     * read again. Returns the connections it erased.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public long eraseSelected(SortedMap<Long, List<Long>> connectionsByWorkspace) {
        long erased = 0;
        for (var entry : connectionsByWorkspace.entrySet()) {
            var locked = workspaces.lock(entry.getKey());
            if (locked.isEmpty()) continue;
            var workspace = locked.get();
            // A selection frozen while a group was stored as personal names a namespace that is not a person's.
            if (!workspace.personal()) continue;
            if (!workspace.purged()) {
                awaitPurge(workspace.id(), entry.getValue());
                continue;
            }
            if (!workspace.erased()) eraseWorkspace(workspace, entry.getValue());
            erased += eraseConnections(workspace.id(), entry.getValue());
        }
        return erased;
    }

    /** Whether {@link #eraseSelected} still erases this connection of a person, or records it for a purge. */
    @Transactional(readOnly = true)
    public boolean isLeft(long workspaceId, long connectionId) {
        return workspaces.isPersonal(workspaceId)
                && !pending.findConnectionIds(workspaceId).contains(connectionId);
    }

    /**
     * The purge of a workspace, which holds the workspace row: erases the namespace that a person erasure left for the
     * purge, with the source connections that the workspace got after the request. A workspace with nothing pending,
     * already erased or not personal stays as it is.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void erasePending(long workspaceId) {
        owners.keepWorkspaceJob(workspaceId);
        var locked = workspaces.lock(workspaceId);
        if (locked.isEmpty() || locked.get().erased() || !locked.get().personal()) return;
        if (pending.findConnectionIds(workspaceId).isEmpty()) return;
        List<Long> named = connections.findIdsByWorkspaceIdAndKindIn(workspaceId, tools.sourceKinds());
        eraseWorkspace(locked.get(), named);
        eraseConnections(workspaceId, named);
    }

    /**
     * The instance admin's remedy for a person erasure that completed before a purge could erase the namespace: erases
     * the namespace of this purged personal workspace and the given connections. Under the workspace lock it checks
     * again that the workspace is purged, personal, not erased yet and no group's, and that every id is a source-control
     * connection of it. A failed check changes nothing, and neither does an erasure that cannot be audited
     * (#6172). The journal fact lets a recovery repeat it ({@link NamespaceErasureRecoveryAdapter}).
     */
    @Transactional
    public int eraseConfirmed(long actingAccountId, long workspaceId, Collection<Long> connectionIds) {
        owners.ofWorkspaceJob(workspaceId);
        List<Long> confirmed = connectionIds.stream().distinct().sorted().toList();
        var workspace = workspaces.lock(workspaceId).orElseThrow(() -> refused("The workspace does not exist."));
        if (!workspace.purged() || !workspace.personal())
            throw refused("Only a purged personal workspace's namespace can be erased.");
        if (workspace.erased()) throw refused("This workspace's namespace is erased already.");
        for (GroupConnections provider : groups) {
            if (provider.belongsToGroup(workspaceId))
                throw refused("The workspace belongs to a " + provider.kind().displayName()
                        + " group, so its namespace is not a person's.");
        }
        if (!areSourceConnections(workspaceId, confirmed))
            throw refused("Every connection must be a "
                    + tools.sourceKinds().stream()
                            .map(IntegrationKind::displayName)
                            .collect(Collectors.joining(" or "))
                    + " connection of this workspace.");
        eraseWorkspace(workspace, confirmed);
        int erased = confirmed.isEmpty() ? 0 : eraseConnections(workspaceId, confirmed);
        if (!audit.adminAction(new AdminAction.NamespaceRemedied(actingAccountId, workspaceId, erased))) {
            throw new IllegalStateException("The audit event of a namespace remedy could not be recorded");
        }
        journal.record(
                PrivacyJournalKind.NAMESPACE_ERASED, Map.of("workspaceId", workspaceId, "connectionIds", confirmed));
        return erased;
    }

    private boolean areSourceConnections(long workspaceId, List<Long> connectionIds) {
        return connections.countByWorkspaceIdAndIdInAndKindIn(workspaceId, connectionIds, tools.sourceKinds())
                == connectionIds.size();
    }

    /** Returns how many changed. A connection that is erased already is not counted again. */
    private int eraseConnections(long workspaceId, List<Long> connectionIds) {
        return connections.eraseLogin(workspaceId, connectionIds.toArray(Long[]::new), ERASED_CONNECTION_NAME);
    }

    private static ResponseStatusException refused(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }

    /** The workspace still uses its login as its namespace, so its purge erases these connections later. */
    private void awaitPurge(long workspaceId, List<Long> selected) {
        workspaces.markPending(workspaceId);
        pending.awaitPurge(workspaceId, selected.toArray(Long[]::new));
    }

    private void eraseWorkspace(WorkspaceNamespaceErasure.State workspace, List<Long> selected) {
        List<String> names = new ArrayList<>(List.of(workspace.login(), workspace.slug()));
        names.addAll(connections.findDisplayNamesForErasure(workspace.id(), selected.toArray(Long[]::new)));
        workspaces.replace(workspace, replacement(workspace.id(), names), ERASED_DISPLAY_NAME);
        pending.deleteByWorkspace(workspace.id());
    }

    /**
     * The name that replaces the namespace: {@code erased-<id>}, then {@code erased-<id>-<n>}, then a random suffix. A
     * candidate that equals a name of the namespace, case-folded or as a slug label (GitLab's {@code erased_42} labels
     * to {@code erased-42}), would keep that name, so it is skipped like an unavailable one.
     */
    private String replacement(long workspaceId, List<String> names) {
        Set<String> kept = new HashSet<>();
        for (String name : names) {
            if (name.isBlank()) continue;
            kept.add(name.toLowerCase(Locale.ROOT));
            kept.add(slugs.label(name));
        }
        String base = "erased-" + workspaceId;
        var candidates = Stream.concat(
                IntStream.rangeClosed(0, CANDIDATES).mapToObj(n -> n == 0 ? base : base + "-" + n),
                Stream.generate(() -> base + "-" + UUID.randomUUID().toString().substring(0, 8))
                        .limit(RANDOM_CANDIDATES));
        return candidates
                .filter(candidate -> !kept.contains(candidate) && slugs.isAvailable(candidate))
                .findFirst()
                .orElseThrow(() ->
                        new IllegalStateException("No replacement name is free for erased workspace " + workspaceId));
    }
}
