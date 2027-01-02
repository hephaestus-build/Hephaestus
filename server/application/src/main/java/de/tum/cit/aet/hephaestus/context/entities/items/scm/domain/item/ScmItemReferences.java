package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.access.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.context.access.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredSource;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemReferenceSource;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class ScmItemReferences implements ItemReferenceSource.Local {
    private final ScmItemRows items;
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
        var preferred = new HashMap<Long, Long>();
        for (var item : items) {
            if (item.workspaceId() == workspaceId && item.connectionId() != null)
                preferred.put(item.itemId(), item.connectionId());
        }
        var visible = readIds(workspaceId, accountId, ids, currentOnly, preferred);
        var result = new HashMap<Long, Preview>();
        for (var item : items) {
            var preview = visible.get(item.itemId());
            if (item.workspaceId() != workspaceId
                    || preview == null
                    || !(preview.reference() instanceof ProviderReference.Visible reference)
                    || !reference.kind().equals(item.kind().value())
                    || !reference.origin().provider().equals(item.sourceTool())) continue;
            result.put(item.itemId(), preview);
        }
        return result;
    }

    private static Feature feature(ItemKind kind) {
        if (kind.isIssue()) return Feature.ISSUES;
        if (ScmItemEvents.CHANGES.contains(kind)) return Feature.CHANGES;
        return Feature.FILES;
    }

    /**
     * The preview of each item, as a connection reads it that gives the account the kind of the item. The grant of one
     * connection never shows what another connection knows.
     */
    Map<Long, Preview> readIds(long workspaceId, long accountId, List<Long> ids, boolean currentOnly) {
        return readIds(workspaceId, accountId, ids, currentOnly, Map.of());
    }

    private Map<Long, Preview> readIds(
            long workspaceId, long accountId, List<Long> ids, boolean currentOnly, Map<Long, Long> preferred) {
        if (ids.isEmpty()) return Map.of();
        var rows = items.find(workspaceId, ids).stream()
                .filter(ScmItemReferences::isShown)
                .toList();
        if (rows.isEmpty()) return Map.of();
        var readers = items.readers(workspaceId, rows);
        var all = references.page(workspaceId);
        var allowed = access.features(workspaceId, accountId);
        var result = new HashMap<Long, Preview>();
        for (var row : rows) {
            var work = row.work();
            boolean deleted = work != null && work.deleted();
            if (currentOnly && work != null && (deleted || work.erased())) continue;
            var kind = new ItemKind(row.item().getKind());
            long repositoryId = row.repository().id();
            // A reader who may read anything in a repository may see its name.
            var connection = readers.getOrDefault(row.item().getId(), List.of()).stream()
                    .filter(one -> {
                        var granted = granted(allowed, one, repositoryId);
                        return kind.isRepository() ? !granted.isEmpty() : granted.contains(feature(kind));
                    })
                    .min(Comparator.comparing(
                            one -> !one.equals(preferred.get(row.item().getId()))));
            if (connection.isEmpty()) continue;
            var page = all.onConnection(connection.get());
            var provider = row.repository().serverId();
            var repository = page.repository(
                    provider,
                    repositoryId,
                    row.repository().path(),
                    row.repository().url());
            if (!(repository instanceof ProviderReference.Visible place)) continue;
            ProviderReference reference;
            if (work == null) reference = place;
            else
                reference = page.work(
                        provider, work.id(), kind, work.number(), work.title(), work.url(), work.draft(), place);
            if (deleted && reference instanceof ProviderReference.Visible visible) {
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
            var at = work == null
                    ? row.repository().changedAt()
                    : work.updatedAt() != null ? work.updatedAt() : work.createdAt();
            var revision = work != null
                            && granted(allowed, connection.get(), repositoryId).contains(Feature.FILES)
                    ? work.revision()
                    : null;
            if (revision != null && !revision.matches("[0-9a-f]{40}|[0-9a-f]{64}")) revision = null;
            result.put(row.item().getId(), new Preview(reference, at, revision, at == null ? null : activity(work)));
        }
        return result;
    }

    private static Set<Feature> granted(
            Map<RepositoryReadAccess.Source, Set<Feature>> allowed, long connectionId, long repositoryId) {
        return allowed.getOrDefault(new RepositoryReadAccess.Source(connectionId, repositoryId), Set.of());
    }

    /** A removed item alone proves no deletion. Only work that its tool deleted is still named, as removed. */
    private static boolean isShown(ScmItemRows.Row row) {
        var item = row.item();
        var work = row.work();
        if (item.getRootRemoved()) return false;
        if (work == null) return !item.getRemoved();
        if (work.hidden() || (item.getRemoved() && !work.deleted())) return false;
        return !work.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW) || (!item.getHolderRemoved() && !work.deleted());
    }

    private static String activity(@Nullable StoredSource work) {
        if (work == null) return "UPDATED";
        if (work.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW)) return "SUBMITTED";
        return work.updatedAt() == null ? "CREATED" : "UPDATED";
    }
}
