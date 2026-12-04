package de.tum.cit.aet.hephaestus.integration.scm.privacy;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionLoginErasure;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceNamespaceErasure;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceSlugService;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.SortedMap;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erases the provider namespace of a person's purged personal workspace (#6172): its login, slug and display name give
 * way to {@code erased-<id>}, and the selected connections lose the login. The installation step erases a workspace
 * that is already purged. For one that is still live it records the selected connections, and the purge of the
 * workspace erases them ({@link ErasedNamespacePurgeContributor}). The workspace records when its namespace was
 * erased, so neither path renames it twice.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ErasedNamespaces {
    static final String ERASED_DISPLAY_NAME = "Erased workspace";
    static final String ERASED_CONNECTION_NAME = "Erased connection";
    private static final int CANDIDATES = 50;
    private static final int RANDOM_CANDIDATES = 10;

    private final NamespaceErasureConnectionRepository pending;
    private final WorkspaceNamespaceErasure workspaces;
    private final ConnectionLoginErasure connections;
    private final WorkspaceSlugService slugs;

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
            if (!workspace.purged()) {
                awaitPurge(workspace.id(), entry.getValue());
                continue;
            }
            if (!workspace.erased()) eraseWorkspace(workspace, entry.getValue());
            erased += connections.erase(workspace.id(), entry.getValue(), ERASED_CONNECTION_NAME);
        }
        return erased;
    }

    /**
     * The purge of a workspace, which holds the workspace row: erases the namespace that a person erasure left for the
     * purge. A workspace with nothing pending, or already erased, stays as it is.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void erasePending(long workspaceId) {
        var locked = workspaces.lock(workspaceId);
        if (locked.isEmpty() || locked.get().erased()) return;
        List<Long> awaiting = pending.findConnectionIds(workspaceId);
        if (awaiting.isEmpty()) return;
        eraseWorkspace(locked.get(), awaiting);
        connections.erase(workspaceId, awaiting, ERASED_CONNECTION_NAME);
    }

    /** The workspace still uses its login as its namespace, so its purge erases these connections later. */
    private void awaitPurge(long workspaceId, List<Long> selected) {
        workspaces.markPending(workspaceId);
        pending.awaitPurge(workspaceId, selected.toArray(Long[]::new));
    }

    private void eraseWorkspace(WorkspaceNamespaceErasure.State workspace, List<Long> selected) {
        List<String> names = new ArrayList<>(List.of(workspace.login(), workspace.slug()));
        names.addAll(connections.names(workspace.id(), selected));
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
