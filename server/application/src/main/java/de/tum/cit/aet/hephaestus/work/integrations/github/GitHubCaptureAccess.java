package de.tum.cit.aet.hephaestus.work.integrations.github;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.Repository;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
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

    record Admission(
            ActiveConnection connection, Repository repository, ItemSnapshot pin, RepositoryReadAccess.Grant grant) {}

    /** @param version null for the version of now */
    Optional<Admission> admit(ItemRef item, @Nullable ItemVersion version, long reader, SourceUsePurpose purpose) {
        Long connection = item.connectionId();
        if (reader <= 0
                || connection == null
                || !IntegrationKind.GITHUB.name().equals(item.sourceTool())
                || !ScmItemEvents.ALL.contains(item.kind())
                || !access.permits(item, purpose)) return Optional.empty();
        var active = connections
                .findActive(item.workspaceId(), connection)
                .filter(row -> row.kind().equals(IntegrationKind.GITHUB))
                .orElse(null);
        if (active == null || active.connectionId() != connection) return Optional.empty();
        var work = item.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW)
                ? items.parent(item, ScmItemEvents.PULL_REQUEST)
                : item;
        var root = work.kind().equals(ScmItemEvents.REPOSITORY) ? work : items.parent(work, ScmItemEvents.REPOSITORY);
        Long repositoryId = root.sourceId();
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
