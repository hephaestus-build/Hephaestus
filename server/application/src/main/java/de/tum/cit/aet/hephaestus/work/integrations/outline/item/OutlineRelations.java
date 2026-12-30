package de.tum.cit.aet.hephaestus.work.integrations.outline.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.AdmittedWorkItemDTO;
import de.tum.cit.aet.hephaestus.work.api.WorkRelationDTO;
import de.tum.cit.aet.hephaestus.work.api.WorkRelationDTO.WorkRelationKind;
import de.tum.cit.aet.hephaestus.work.api.WorkRelations;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineWorkRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
@Transactional(readOnly = true)
class OutlineRelations implements WorkRelations {
    private final OutlineWorkRepository documents;
    private final OutlineReferences references;

    @Override
    public List<WorkRelationDTO> related(
            ItemRef root, long accountId, ProviderReference.Visible reference, @Nullable String revision, int limit) {
        return related(root.workspaceId(), accountId, List.of(new Root(root, reference, revision)), limit)
                .getOrDefault(root.itemId(), List.of());
    }

    @Override
    public Map<Long, List<WorkRelationDTO>> related(long workspaceId, long accountId, List<Root> roots) {
        return related(workspaceId, accountId, roots, 1);
    }

    private Map<Long, List<WorkRelationDTO>> related(long workspace, long accountId, List<Root> roots, int limit) {
        if (accountId <= 0 || limit <= 0) return Map.of();
        var requested = new LinkedHashMap<Long, Root>();
        for (var root : roots) {
            var item = root.item();
            if (item.workspaceId() == workspace
                    && item.parentId() == null
                    && item.sourceId() != null
                    && DocumentEvents.DOCUMENT.equals(item.kind())
                    && IntegrationKind.OUTLINE.name().equals(item.sourceTool())
                    && root.revision() != null) requested.put(item.itemId(), root);
        }
        if (requested.isEmpty()) return Map.of();
        var ids = List.copyOf(requested.keySet());
        var links = documents.relatives(workspace, ids);
        if (links.isEmpty()) return Map.of();
        var batch = new LinkedHashMap<Long, ItemRef>();
        for (var link : links) {
            batch.put(
                    link.targetItem(),
                    new ItemRef(
                            workspace,
                            link.targetItem(),
                            DocumentEvents.DOCUMENT,
                            link.targetDocument(),
                            null,
                            null,
                            link.connection(),
                            IntegrationKind.OUTLINE.name()));
        }
        requested.forEach((id, root) -> batch.put(id, root.item()));
        var admitted = references.preview(workspace, accountId, List.copyOf(batch.values()));
        var confirmed = Set.copyOf(documents.relatives(workspace, ids));
        var result = new HashMap<Long, List<WorkRelationDTO>>();
        for (var link : links) {
            var root = requested.get(link.rootItem());
            var current = admitted.get(link.rootItem());
            var preview = admitted.get(link.targetItem());
            if (root == null
                    || current == null
                    || preview == null
                    || !confirmed.contains(link)
                    || !Objects.equals(root.item().connectionId(), link.connection())
                    || !Objects.equals(root.item().sourceId(), link.rootDocument())
                    || !Long.toString(link.revision()).equals(root.revision())
                    || !root.reference().equals(current.reference())
                    || !Objects.equals(root.revision(), current.revision())
                    || !(preview.reference() instanceof ProviderReference.Visible visible)
                    || !root.reference().origin().equals(visible.origin())) continue;
            // A missing path on the child also covers an inaccessible ancestor or a cycle.
            if ((link.parent() ? root.reference() : visible).path() == null) continue;
            var relations = result.computeIfAbsent(link.rootItem(), ignored -> new ArrayList<>());
            if (relations.size() < limit)
                relations.add(new WorkRelationDTO(
                        link.parent() ? WorkRelationKind.PARENT : WorkRelationKind.CHILD,
                        new AdmittedWorkItemDTO(
                                Long.toString(link.targetItem()),
                                DocumentEvents.DOCUMENT.value(),
                                visible,
                                preview.lastActivityAt(),
                                preview.lastActivityKind())));
        }
        return result;
    }
}
