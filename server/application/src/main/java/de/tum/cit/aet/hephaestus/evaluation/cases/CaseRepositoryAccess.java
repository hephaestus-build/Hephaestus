package de.tum.cit.aet.hephaestus.evaluation.cases;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class CaseRepositoryAccess {
    private final RepositoryReadAccess repositories;
    private final ProductReferenceQuery references;
    private final ItemDescriptorRegistry descriptors;

    // Item references can read the same workspace-owned repository grants as confirms.
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Map<Long, ProductReferenceQuery.ReferencedItem> items(long workspaceId, List<Long> ids) {
        return references.referenced(workspaceId, ids);
    }

    // The case transaction belongs to a person. A private repository's reader list belongs to the workspace.
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public boolean confirms(ItemRef item, long accountId, Set<Long> sources, Set<DiscussionEntries.Entry> discussion) {
        if (item.connectionId() == null || sources.isEmpty()) return false;
        var grants = repositories.features(item.workspaceId(), accountId);
        // Saved cases record the linked issues and the source repositories separately.
        boolean includesIssues =
                discussion.stream().anyMatch(entry -> entry.kind() == DiscussionEntries.Kind.LINKED_ISSUE);
        if (!(descriptors.require(item.kind()) instanceof ItemDescriptor.RepositoryWork work)) return false;
        var required = work.repositoryFeatures();
        if (required.isEmpty()) return false;
        var all = new HashSet<>(required);
        if (includesIssues) all.add(Feature.ISSUES);
        return sources.stream().allMatch(id -> RepositoryReadAccess.permits(grants, id, all));
    }
}
