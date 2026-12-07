package de.tum.cit.aet.hephaestus.practices.result;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.practices.spi.SealedReviewReads;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SealedReviewReadsService implements SealedReviewReads {
    private final ResultRepository results;
    private final ResultProofMapper proof;
    private final ItemIndexService items;
    private final SubmittedVersions versions;
    private final PersonProcessingSuppression suppression;

    @Override
    @Transactional(readOnly = true)
    public List<AdmittedResultSnapshot> forTeam(long workspaceId, UUID teamId, UUID reviewId) {
        var linked = results.findOfTeamReview(workspaceId, teamId, reviewId).stream()
                .filter(Result::isAdmissibleProof)
                .toList();
        if (linked.isEmpty()) return List.of();
        // An active erasure deletes a frozen result in a later step than the rows that name its people (#5223).
        // Until then no team packet reads it, so one frozen result voids the review, as an ended version does.
        if (!suppression
                .suppressedResults(linked.stream().map(Result::getId).toList())
                .isEmpty()) return List.of();
        var itemRows = items.findAll(
                workspaceId, linked.stream().map(Result::getItemId).distinct().toList());
        List<SubmittedVersions.Ref> refs = new ArrayList<>();
        Map<String, Set<Long>> sources = new HashMap<>();
        for (var result : linked) {
            var item = itemRows.get(result.getItemId());
            if (item == null || !item.kind().isTeamWork()) return List.of();
            var ref = SubmittedVersions.Ref.of(item.sourceId(), result.getItemVersion());
            // All results of one review read one version, so a result that names no version voids the whole review.
            if (ref == null) return List.of();
            refs.add(ref);
            sources.computeIfAbsent(item.kind().value(), kind -> new HashSet<>())
                    .add(ref.teamItemId());
        }
        var states = versions.states(workspaceId, refs);
        if (refs.stream().anyMatch(ref -> states.get(ref) != SubmittedVersions.State.AVAILABLE)) return List.of();
        if (sources.entrySet().stream()
                .anyMatch(source -> !suppression
                        .suppressedSources(workspaceId, source.getKey(), source.getValue())
                        .isEmpty())) return List.of();
        var snapshots = proof.snapshots(workspaceId, linked);
        return linked.stream()
                .map(result -> Objects.requireNonNull(snapshots.get(result.getId())))
                .toList();
    }
}
