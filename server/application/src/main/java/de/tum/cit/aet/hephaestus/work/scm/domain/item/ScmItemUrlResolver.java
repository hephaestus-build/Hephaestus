package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.workurl.ReviewedWorkUrls;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemUrlResolver;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmItemUrlResolver implements ItemUrlResolver {
    private final ActiveConnections connections;
    private final IntegrationManifestRegistry manifests;
    private final ScmItemQueryRepository items;

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<ItemRef> resolve(long workspaceId, String url, @Nullable String sourceKey) {
        var page = ReviewedWorkUrls.page(url);
        if (page.isEmpty()) return Optional.empty();
        ItemRef found = null;
        for (var connection : connections.activeSources(workspaceId)) {
            if (sourceKey != null && !sourceKey.equals(Long.toString(connection.connectionId()))) continue;
            var kind = connection.kind();
            // The stored provider has no slash at the end; a connection can have one.
            String server = StringUtils.trimTrailingCharacter(connection.serverUrl(), '/');
            if (!ReviewedWorkUrls.configuredOrigin(server)
                    .map(page.get().origin()::equals)
                    .orElse(false)) continue;
            var address = ScmManifest.find(manifests, kind).flatMap(adapter -> adapter.workAddress(page.get()));
            if (address.isEmpty()) continue;
            var work = address.get();
            var matches = items.atAddress(workspaceId, connection.connectionId(), kind.name(), server, work);
            if (matches.isEmpty()) continue;
            if (matches.size() != 1) return Optional.empty();
            var match = matches.getFirst();
            // Several connections can read the repository of this work.
            if (found != null && found.itemId() != match.getId()) return Optional.empty();
            found = new ItemRef(
                    workspaceId,
                    match.getId(),
                    work.kind(),
                    match.getSourceId(),
                    match.getParentId(),
                    null,
                    match.getConnectionId(),
                    kind.name());
        }
        return Optional.ofNullable(found);
    }
}
