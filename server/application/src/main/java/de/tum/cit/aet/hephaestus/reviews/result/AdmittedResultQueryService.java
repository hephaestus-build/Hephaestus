package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class AdmittedResultQueryService implements AdmittedResultQuery {
    private final ReviewRepository reviews;
    private final ResultRepository results;
    private final ResultProofMapper proof;

    @Override
    @Transactional(readOnly = true)
    public List<AdmittedResultSnapshot> forAttempt(long workspaceId, UUID reviewId, UUID jobId, int attempt) {
        if (attempt < 0 || reviews.findByIdAndWorkspaceId(reviewId, workspaceId).isEmpty()) return List.of();
        var rows = results.ofJob(workspaceId, reviewId, jobId, attempt).stream()
                .filter(row -> row.isAdmissibleProof())
                .toList();
        if (rows.isEmpty()) return List.of();
        var snapshots = proof.snapshots(workspaceId, rows);
        return rows.stream()
                .map(row -> Objects.requireNonNull(snapshots.get(row.getId())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> ended(long workspaceId, Collection<UUID> ids) {
        return ids.isEmpty() ? Set.of() : Set.copyOf(results.findEndedIds(workspaceId, ids));
    }
}
