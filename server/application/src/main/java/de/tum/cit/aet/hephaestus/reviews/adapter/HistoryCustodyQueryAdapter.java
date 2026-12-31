package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class HistoryCustodyQueryAdapter implements HistoryCustodyQuery {
    private final EvidenceReceipts copies;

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
}
