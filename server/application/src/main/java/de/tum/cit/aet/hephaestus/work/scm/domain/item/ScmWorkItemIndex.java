package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemImports;
import de.tum.cit.aet.hephaestus.work.api.ItemMentions;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ScmWorkItemIndex {
    private final ItemImports imports;
    private final ItemMentions mentions;
    private final ScmItemQueryRepository queries;
    private final ScmRepositoryAccess access;

    record Selection(
            WorkspaceConnectionRef source, ConnectionVersion version, StoredRepository repository, ItemRef root) {}

    Selection select(
            long workspace, long connectionId, StoredRepository repository, IdentityProviderLookup.Provider provider) {
        var connection = access.connection(workspace, connectionId, repository, provider);
        var source =
                new WorkspaceConnectionRef(connection.kind(), workspace, connection.providerAccountId(), connectionId);
        var fence = connection.fencingToken();
        var version = new ConnectionVersion(fence.lifecycleGeneration(), fence.credentialGeneration());
        var kind = new ItemKind(
                source.kind().equals(IntegrationKind.GITHUB) ? ItemKind.GITHUB_REPOSITORY : ItemKind.GITLAB_PROJECT);
        var root = imports.supply(source, version, kind, Long.toString(repository.nativeId()), null);
        return new Selection(source, version, repository, root);
    }

    void reconcile(Selection selection) {
        var source = selection.source();
        for (var row : queries.live(
                source.workspaceId(), source.connectionId(), selection.root().itemId())) {
            supply(selection, row, selection.root().itemId());
        }
    }

    Optional<ItemRef> select(Selection selection, long id, List<String> kinds, long parentItemId) {
        var source = selection.source();
        return queries.nativeWork(
                        source.workspaceId(),
                        source.connectionId(),
                        selection.root().itemId(),
                        id,
                        kinds)
                .map(row -> supply(selection, row, parentItemId));
    }

    private ItemRef supply(Selection selection, ScmItemQueryRepository.NativeWork row, long parentItemId) {
        var selected = imports.supply(
                selection.source(), selection.version(), new ItemKind(row.kind()), row.nativeId(), parentItemId);
        if (row.updated() != null && row.url() != null) {
            var links = ItemContent.urls(row.url());
            mentions.stored(
                    selected,
                    "description",
                    row.updated().toString(),
                    links,
                    Map.of(
                            "title",
                            Objects.requireNonNullElse(row.title(), ""),
                            "body",
                            Objects.requireNonNullElse(row.body(), "")));
        }
        return selected;
    }
}
