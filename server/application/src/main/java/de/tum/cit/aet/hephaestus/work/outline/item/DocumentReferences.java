package de.tum.cit.aet.hephaestus.work.outline.item;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.registry.WorkReferences;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemReferenceSource;
import de.tum.cit.aet.hephaestus.work.spi.PublicRepositoryVisibility;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
public class DocumentReferences implements ItemReferenceSource {
    private final OutlineDocumentRepository documents;
    private final Outline servers;
    private final AccountIdentityQuery accounts;
    private final IdentityProviderLookup providers;
    private final OutlineOriginPolicy origins;
    private final WorkReferences words;
    private final PublicRepositoryVisibility freshness;

    @Override
    public Map<Long, ProviderReference> references(long workspaceId, long accountId, Collection<ItemRef> items) {
        var ids = ItemReferenceSource.bySource(workspaceId, items, DocumentEvents.DOCUMENT);
        if (ids.isEmpty()) return Map.of();
        var links = accounts.activeLinksForAccount(accountId);
        if (links.isEmpty()) return Map.of();
        var instances = providers.requireByIds(links.stream()
                .map(AccountIdentityQuery.IdentityView::providerId)
                .collect(Collectors.toSet()));
        var result = new HashMap<Long, ProviderReference>();
        for (var server : servers.active(workspaceId)) {
            var url = server.serverUrl();
            if (!server.active() || server.workspaceId() != workspaceId || url == null || !origins.allows(url))
                continue;
            var matching = links.stream()
                    .filter(link -> {
                        var provider = instances.get(link.providerId());
                        return provider != null
                                && IntegrationKind.of(provider.type()) == IntegrationKind.OUTLINE
                                && ScmOrigin.same(url, provider.serverUrl())
                                && link.providerTeamId().equals(server.providerTeamId())
                                && !link.providerUserKey().isBlank();
                    })
                    .toList();
            if (matching.size() != 1) continue;
            var origin = ProviderReference.Origin.connection(server.connectionId(), IntegrationKind.OUTLINE, url);
            for (var row : documents.references(
                    workspaceId,
                    server,
                    matching.getFirst().providerUserKey(),
                    ids.keySet(),
                    freshness.maxAgeSeconds())) {
                var id = ids.get(row.getId());
                if (id == null) continue;
                result.put(
                        id,
                        new ProviderReference.Visible(
                                "AVAILABLE",
                                Long.toString(row.getId()),
                                DocumentEvents.DOCUMENT.value(),
                                origin,
                                words.noun(IntegrationKind.OUTLINE, DocumentEvents.DOCUMENT),
                                null,
                                row.getTitle(),
                                null,
                                null,
                                null,
                                row.getArchived() ? new ProviderReference.State("ARCHIVED", "Archived", null) : null,
                                null,
                                ProviderReference.UNAVAILABLE));
            }
        }
        return result;
    }
}
