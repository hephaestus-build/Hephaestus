package de.tum.cit.aet.hephaestus.work.submission.adapter;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.submission.capture.CapturedVersionRepository;
import de.tum.cit.aet.hephaestus.work.submission.capture.CapturedVersionRepository.Held;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class CapturedWorkExportAdapter {
    private final CapturedVersionRepository captures;
    private final WorkspaceSummaryQuery workspaces;

    // ExportGenerationWorker binds the owner and holds the source fence before this read.
    public List<Version> versions(long accountId) {
        var held =
                captures.findHeldBy(accountId).stream().filter(Held::available).toList();
        var named = workspaces.findAllByIds(held.stream().map(Held::workspaceId).collect(Collectors.toSet()));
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

    /**
     * One captured version, oldest first.
     *
     * @param extent WHOLE_PAGE when the owner sent the whole page, PART_OF_PAGE when they sent less
     * @param content exactly the bytes that the owner sent
     */
    @SuppressWarnings("ArrayRecordComponent") // Written to the export once, never compared.
    public record Version(
            String workspace,
            UUID versionId,
            String kind,
            @Nullable String title,
            String extent,
            Instant capturedAt,
            Instant expiresAt,
            byte[] content) {}
}
