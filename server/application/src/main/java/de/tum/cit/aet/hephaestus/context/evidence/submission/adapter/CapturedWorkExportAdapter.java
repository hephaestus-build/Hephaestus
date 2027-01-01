package de.tum.cit.aet.hephaestus.context.evidence.submission.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.adapter.CapturedVersions;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedVersionRepository;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedVersionRepository.Held;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class CapturedWorkExportAdapter implements CapturedVersions {
    private final CapturedVersionRepository captures;
    private final Workspaces workspaces;

    // ExportGenerationWorker binds the owner and holds the source fence before this read.
    @Override
    public List<Version> versions(long accountId) {
        var held =
                captures.findHeldBy(accountId).stream().filter(Held::available).toList();
        var named = workspaces.findAll(held.stream().map(Held::workspaceId).collect(Collectors.toSet()));
        // A version that ends between the two reads is left out.
        return held.stream()
                .flatMap(version -> captures.findContent(version.workspaceId(), accountId, version.versionId()).stream()
                        .map(content -> new Version(
                                // Captured work goes with its workspace, so every version that was read has its
                                // workspace.
                                Objects.requireNonNull(named.get(version.workspaceId()))
                                        .slug(),
                                version.versionId(),
                                version.kind(),
                                version.title(),
                                version.extent(),
                                version.capturedAt(),
                                version.expiresAt(),
                                content)))
                .toList();
    }
}
