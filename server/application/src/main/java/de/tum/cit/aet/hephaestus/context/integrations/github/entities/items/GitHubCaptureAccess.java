package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.context.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubCaptureAccess {
    private final ScmItemService pins;
    private final ScmItemAccess items;
    private final ScmItemSourceAccess access;
    private final RepositoryReadAccess readers;
    private final ActiveConnections connections;
    private final RepositoryRepository repositories;

    Optional<Long> storedId(ItemRef item, long connectionId) {
        return repositories.workId(
                item.workspaceId(), connectionId, item.itemId(), item.kind().value());
    }

    record Admission(
            ActiveConnection connection, Repository repository, ItemSnapshot pin, RepositoryReadAccess.Grant grant) {}

    /** @param version null for the version of now */
    Optional<Admission> admit(ItemRef item, @Nullable ItemVersion version, long reader, SourceUsePurpose purpose) {
        Long connection = item.connectionId();
        if (reader <= 0
                || connection == null
                || !IntegrationKind.GITHUB.name().equals(item.sourceTool())
                || !item.kind().isRepositoryWork()
                || !access.permits(item, purpose)) return Optional.empty();
        var active = connections
                .findActive(item.workspaceId(), connection)
                .filter(row -> row.kind().equals(IntegrationKind.GITHUB))
                .orElse(null);
        if (active == null || active.connectionId() != connection) return Optional.empty();
        var work = item.kind().value().equals(ItemKind.GITHUB_PULL_REQUEST_REVIEW)
                ? items.parent(item, new ItemKind(ItemKind.GITHUB_PULL_REQUEST))
                : item;
        var root = work.kind().isRepository() ? work : items.parent(work, new ItemKind(ItemKind.GITHUB_REPOSITORY));
        Long repositoryId = repositories
                .selected(item.workspaceId(), connection, root.itemId())
                .orElse(null);
        if (repositoryId == null || !connection.equals(root.connectionId()) || !connection.equals(work.connectionId()))
            return Optional.empty();
        var grant = readers.proof(item.workspaceId(), connection, repositoryId, reader)
                .orElse(null);
        if (grant == null) return Optional.empty();
        var pin = pins.pin(item, version);
        var source = pin.integration();
        if (source == null
                || source.connectionId() != connection
                || source.workspaceId() != item.workspaceId()
                || !IntegrationKind.GITHUB.equals(source.kind())) return Optional.empty();
        var repo = repositories.findById(repositoryId).orElse(null);
        if (repo == null) return Optional.empty();
        return Optional.of(new Admission(active, repo, pin, grant));
    }
}
