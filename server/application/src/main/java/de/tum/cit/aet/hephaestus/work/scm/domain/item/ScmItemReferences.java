package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemReferenceSource;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ScmItemReferences implements ItemReferenceSource {
    private final ScmItemQueryRepository queries;
    private final RepositoryReadAccess access;
    private final ScmReferences references;

    @Override
    public Map<Long, ProviderReference> references(long workspaceId, long accountId, Collection<ItemRef> items) {
        var ids = items.stream()
                .filter(item -> item.workspaceId() == workspaceId && ScmItemEvents.ALL.contains(item.kind()))
                .map(ItemRef::itemId)
                .toList();
        if (ids.isEmpty()) return Map.of();
        var rows = queries.references(workspaceId, ids, ScmItemAccess.KINDS);
        if (rows.isEmpty()) return Map.of();
        var page = references.page(workspaceId);
        var allowed = access.confirmedForAll(
                workspaceId,
                rows.stream()
                        .map(ScmItemQueryRepository.ReferenceRow::getRepositoryId)
                        .toList(),
                () -> List.of(accountId));
        var result = new HashMap<Long, ProviderReference>();
        for (var row : rows) {
            if (!allowed.contains(row.getRepositoryId())) continue;
            var provider = row.getProviderId();
            var repository = page.repository(provider, row.getRepositoryId(), row.getPath(), row.getRepositoryUrl());
            if (!(repository instanceof ProviderReference.Visible place)
                    || !place.origin().sourceKey().equals(Long.toString(row.getConnectionId()))) continue;
            var kind = new ItemKind(row.getKind());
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
            result.put(row.getId(), reference);
        }
        return result;
    }
}
