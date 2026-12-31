package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemReferenceSource;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class ScmItemReferences implements ItemReferenceSource.Local {
    private final ScmItemQueryRepository queries;
    private final RepositoryReadAccess access;
    private final ScmReferences references;

    @Override
    public Map<Long, ProviderReference> references(long workspaceId, long accountId, Collection<ItemRef> items) {
        var result = new HashMap<Long, ProviderReference>();
        read(workspaceId, accountId, items, false).forEach((id, preview) -> result.put(id, preview.reference()));
        return result;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<Long, Preview> preview(long workspaceId, long accountId, Collection<ItemRef> items) {
        return read(workspaceId, accountId, items, true);
    }

    private Map<Long, Preview> read(long workspaceId, long accountId, Collection<ItemRef> items, boolean currentOnly) {
        var ids = items.stream()
                .filter(item -> item.workspaceId() == workspaceId && ScmItemEvents.ALL.contains(item.kind()))
                .map(ItemRef::itemId)
                .toList();
        var visible = readIds(workspaceId, accountId, ids, currentOnly);
        var result = new HashMap<Long, Preview>();
        for (var item : items) {
            var preview = visible.get(item.itemId());
            if (item.workspaceId() != workspaceId
                    || item.connectionId() == null
                    || preview == null
                    || !(preview.reference() instanceof ProviderReference.Visible reference)
                    || !reference.kind().equals(item.kind().value())
                    || !reference.origin().provider().equals(item.sourceTool())
                    || !reference
                            .origin()
                            .sourceKey()
                            .equals(item.connectionId().toString())) continue;
            result.put(item.itemId(), preview);
        }
        return result;
    }

    private static Feature feature(ItemKind kind) {
        if (kind.equals(ScmItemEvents.ISSUE)) return Feature.ISSUES;
        if (ScmItemEvents.CHANGES.contains(kind)) return Feature.CHANGES;
        return Feature.FILES;
    }

    Map<Long, Preview> readIds(long workspaceId, long accountId, List<Long> ids, boolean currentOnly) {
        if (ids.isEmpty()) return Map.of();
        var rows = queries.references(workspaceId, ids, ScmItemAccess.KINDS);
        if (rows.isEmpty()) return Map.of();
        var all = references.page(workspaceId);
        var allowed = access.features(workspaceId, accountId);
        var result = new HashMap<Long, Preview>();
        for (var row : rows) {
            if (currentOnly && (row.getDeleted() || row.getErased())) continue;
            var kind = new ItemKind(row.getKind());
            // A reader who may read anything in a repository may see its name.
            var needed = kind.equals(ScmItemEvents.REPOSITORY) ? Feature.ALL : Set.of(feature(kind));
            if (needed.stream()
                    .noneMatch(one -> RepositoryReadAccess.permits(allowed, row.getRepositoryId(), Set.of(one))))
                continue;
            var page = all.onConnection(row.getConnectionId());
            var provider = row.getProviderId();
            var repository = page.repository(provider, row.getRepositoryId(), row.getPath(), row.getRepositoryUrl());
            if (!(repository instanceof ProviderReference.Visible place)) continue;
            ProviderReference reference;
            if (kind.equals(ScmItemEvents.REPOSITORY)) reference = place;
            else if (kind.equals(ScmItemEvents.FILE))
                reference = page.file(provider, row.getId(), row.getTitle(), place);
            else
                reference = page.work(
                        provider,
                        row.getSourceId(),
                        kind,
                        row.getNumber(),
                        row.getTitle(),
                        row.getUrl(),
                        row.getDraft(),
                        place);
            if (row.getDeleted() && reference instanceof ProviderReference.Visible visible) {
                reference = new ProviderReference.Visible(
                        "REMOVED",
                        visible.id(),
                        visible.kind(),
                        visible.origin(),
                        visible.noun(),
                        visible.nativeLabel(),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        ProviderReference.UNAVAILABLE);
            }
            var at = row.getActivityAt();
            var revision = RepositoryReadAccess.permits(allowed, row.getRepositoryId(), Set.of(Feature.FILES))
                    ? row.getRevision()
                    : null;
            if (revision != null && !revision.matches("[0-9a-f]{40}|[0-9a-f]{64}")) revision = null;
            result.put(row.getId(), new Preview(reference, at, revision, at == null ? null : row.getActivityKind()));
        }
        return result;
    }
}
