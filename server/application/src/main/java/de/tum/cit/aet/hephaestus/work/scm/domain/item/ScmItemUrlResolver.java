package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.workurl.ReviewedWorkUrls;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemUrlResolver;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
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
    @Transactional(readOnly = true)
    public Optional<ItemRef> resolve(long workspaceId, String url) {
        var page = ReviewedWorkUrls.page(url);
        var connection = connections.findActive(workspaceId);
        if (page.isEmpty() || connection.isEmpty()) return Optional.empty();
        var kind = connection.get().kind();
        // The stored provider has no slash at the end; a connection can have one.
        String server = StringUtils.trimTrailingCharacter(connection.get().serverUrl(), '/');
        if (!ReviewedWorkUrls.configuredOrigin(server)
                .map(page.get().origin()::equals)
                .orElse(false)) return Optional.empty();
        var address = ScmManifest.find(manifests, kind).flatMap(adapter -> adapter.workAddress(page.get()));
        if (address.isEmpty()) return Optional.empty();
        var work = address.get();
        var matches = items.atAddress(
                workspaceId,
                connection.get().connectionId(),
                kind.name(),
                server,
                work.repositoryName(),
                work.kind().value(),
                work.number());
        if (matches.size() != 1) return Optional.empty();
        var match = matches.getFirst();
        return Optional.of(new ItemRef(
                workspaceId,
                match.getId(),
                work.kind(),
                match.getSourceId(),
                match.getParentId(),
                null,
                connection.get().connectionId(),
                kind.name()));
    }
}
