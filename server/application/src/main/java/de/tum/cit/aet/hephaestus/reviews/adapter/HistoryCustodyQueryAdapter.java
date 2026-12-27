package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
public class HistoryCustodyQueryAdapter implements HistoryCustodyQuery {
    private final EvidenceReceipts copies;
    private final ReviewJobRepository jobs;
    private final ObjectMapper mapper;

    @Override
    public HistoryCustody find(long workspaceId, List<UUID> producingJobIds) {
        return copies.custody(workspaceId, producingJobIds, null);
    }

    @Override
    public HistoryCustody findDuringCapture(long workspaceId, UUID jobId, UUID copyId) {
        return copies.custody(workspaceId, List.of(jobId), copyId);
    }

    @Override
    public Map<UUID, HistoryCustody> findEach(long workspaceId, Collection<UUID> producingJobIds) {
        return copies.custodyOfEach(workspaceId, producingJobIds);
    }

    /** The retained manifest keeps its capture time when admission retires the staged files. */
    @Override
    public Map<Receipt, Instant> capturedAt(long workspaceId, Collection<Receipt> receipts) {
        if (receipts.isEmpty()) return Map.of();
        Map<UUID, ReviewJobRepository.CaptureManifest> manifests = new HashMap<>();
        jobs.findCaptureManifests(
                        workspaceId,
                        receipts.stream()
                                .map(Receipt::producingJobId)
                                .distinct()
                                .toList())
                .forEach(job -> manifests.put(job.getId(), job));
        Map<Receipt, Instant> captured = new HashMap<>();
        for (var receipt : receipts) {
            var job = manifests.get(receipt.producingJobId());
            if (job != null && receipt.reviewId().equals(job.getReviewId()))
                capturedAt(job.getManifest()).ifPresent(at -> captured.put(receipt, at));
        }
        return captured;
    }

    private Optional<Instant> capturedAt(@Nullable String manifest) {
        if (manifest == null) return Optional.empty();
        try {
            var node = mapper.readTree(manifest);
            if (!node.isObject()) return Optional.empty();
            return Optional.of(
                    mapper.treeToValue(node, JobFolderIndex.Retained.class).capturedAt());
        } catch (JacksonException invalid) {
            return Optional.empty();
        }
    }
}
