package de.tum.cit.aet.hephaestus.work.outline.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.AdmittedWorkItemDTO;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.api.WorkRelationDTO;
import de.tum.cit.aet.hephaestus.work.api.WorkRelationDTO.WorkRelationKind;
import de.tum.cit.aet.hephaestus.work.api.WorkRelations;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository.Relative;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
class OutlineRelations implements WorkRelations {
    private final OutlineDocumentRepository documents;
    private final ItemIndexService items;
    private final OutlineReferences references;

    @Override
    @Transactional(readOnly = true)
    public List<WorkRelationDTO> related(
            ItemRef root, long accountId, ProviderReference.Visible reference, @Nullable String revision, int limit) {
        Long connection = root.connectionId();
        Long mirror = root.sourceId();
        if (limit <= 0
                || accountId <= 0
                || connection == null
                || mirror == null
                || root.parentId() != null
                || !DocumentEvents.DOCUMENT.equals(root.kind())
                || !IntegrationKind.OUTLINE.name().equals(root.sourceTool())
                || revision == null) return List.of();
        long number;
        try {
            number = Long.parseLong(revision);
        } catch (NumberFormatException invalid) {
            return List.of();
        }
        long workspace = root.workspaceId();
        var page = PageRequest.of(0, 100);
        var links = documents.relatives(workspace, connection, mirror, number, page);
        if (links.isEmpty()) return List.of();
        var source = new WorkspaceConnectionRef(IntegrationKind.OUTLINE, workspace, null, connection);
        var imports =
                items.documentImports(source, links.stream().map(Relative::id).toList());
        if (imports.isEmpty()) return List.of();
        var targets = new HashMap<Long, ItemRef>();
        for (var entry : items.findAllIndexed(workspace, imports).values()) {
            var item = entry.ref();
            if (!entry.removed()
                    && item.workspaceId() == workspace
                    && item.parentId() == null
                    && item.sourceId() != null
                    && connection.equals(item.connectionId())
                    && IntegrationKind.OUTLINE.name().equals(item.sourceTool())
                    && root.kind().equals(item.kind())) targets.put(item.sourceId(), item);
        }
        if (targets.isEmpty()) return List.of();
        var batch = new ArrayList<>(targets.values());
        batch.add(root);
        var admitted = references.preview(workspace, accountId, batch);
        var current = admitted.get(root.itemId());
        if (current == null || !reference.equals(current.reference()) || !revision.equals(current.revision()))
            return List.of();
        // Keep only occurrences whose two mirror versions survived the authorization read.
        var confirmed = Set.copyOf(documents.relatives(workspace, connection, mirror, number, page));
        var result = new ArrayList<WorkRelationDTO>();
        for (var link : links) {
            var target = targets.get(link.id());
            if (target == null || !confirmed.contains(link)) continue;
            var preview = admitted.get(target.itemId());
            if (preview == null
                    || !(preview.reference() instanceof ProviderReference.Visible visible)
                    || !Objects.equals(reference.origin(), visible.origin())) continue;
            // A missing path on the child also covers an inaccessible ancestor or a cycle.
            if ((link.parent() ? reference : visible).path() == null) continue;
            result.add(new WorkRelationDTO(
                    link.parent() ? WorkRelationKind.PARENT : WorkRelationKind.CHILD,
                    new AdmittedWorkItemDTO(
                            Long.toString(target.itemId()),
                            target.kind().value(),
                            visible,
                            preview.lastActivityAt(),
                            preview.lastActivityKind())));
            if (result.size() == limit) break;
        }
        return List.copyOf(result);
    }
}
