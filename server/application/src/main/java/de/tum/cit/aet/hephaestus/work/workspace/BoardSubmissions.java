package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.SharedWorkAiPermission;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class BoardSubmissions {
    private final WorkspaceQueries workspaces;
    private final SharedWorkAiPermission sharedWork;
    private final IntegrationManifestRegistry manifests;

    List<IntegrationKind> permitted(long workspaceId) {
        if (workspaces
                .findById(workspaceId)
                .filter(WorkspaceQueries.ReviewWorkspace::active)
                .filter(sharedWork::takesBoardReviews)
                .isEmpty()) return List.of();
        return manifests.registeredKinds().stream()
                .filter(kind -> manifests.manifestFor(kind).orElseThrow().submittedKinds().stream()
                        .anyMatch(ItemKind::isCapturedWork))
                .sorted()
                .toList();
    }
}
