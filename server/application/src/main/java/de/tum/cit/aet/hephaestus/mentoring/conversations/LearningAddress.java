package de.tum.cit.aet.hephaestus.mentoring.conversations;

import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceAddress;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Where a member opens an outcome, an activity or a resource of their workspace in the web app. */
@Component
@RequiredArgsConstructor
public class LearningAddress {
    private final Workspaces workspaces;
    private final WorkspaceAddress addresses;
    private final LearningEntries learning;
    private final OwnerScope owners;

    /** The addresses by the key of the entry. */
    public Map<String, String> of(long workspaceId, Collection<LearningEntries.Entry> entries) {
        String root = root(workspaceId);
        return entries.stream()
                .collect(Collectors.toMap(LearningEntries.Entry::key, entry -> root + folder(entry) + entry.key()));
    }

    /** Those of the links that open an entry in use. */
    @Transactional(readOnly = true)
    public Set<String> among(long workspaceId, Set<String> links) {
        String root = root(workspaceId);
        if (links.stream().noneMatch(link -> link.startsWith(root))) return Set.of();
        owners.keepWorkspaceJob(workspaceId);
        var known = new HashSet<>(of(workspaceId, learning.inUse(workspaceId)).values());
        known.retainAll(links);
        return Set.copyOf(known);
    }

    private String root(long workspaceId) {
        return addresses.of(workspaces.find(workspaceId).orElseThrow().slug()) + "/learning/";
    }

    private static String folder(LearningEntries.Entry entry) {
        return switch (entry.type().kind()) {
            case OUTCOME -> "outcomes/";
            case ACTIVITY -> "activities/";
            case RESOURCE -> "resources/";
        };
    }
}
