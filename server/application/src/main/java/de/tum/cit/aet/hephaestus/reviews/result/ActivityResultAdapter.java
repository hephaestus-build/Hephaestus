package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.ActivityOutcomes;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class ActivityResultAdapter implements ActivityOutcomes {
    private final CurrentDeveloperLookup developer;
    private final StandingWorkspaceAccess access;
    private final ResultRepository results;
    private final ResultFactsQuery facts;
    private final ResultVisibilityPolicy visibility;

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = PageReadSnapshot.TIMEOUT_SECONDS)
    public Map<Long, ActivityOutcomeDTO> forReader(long workspaceId, long readerAccountId, Collection<Long> itemIds) {
        if (itemIds.isEmpty()
                || !developer.currentDeveloperId().equals(Optional.of(readerAccountId))
                || !access.isMember(workspaceId, readerAccountId)) return Map.of();
        var ids = results.latestOwnActivityResults(workspaceId, readerAccountId, itemIds);
        if (ids.isEmpty()) return Map.of();
        var rows = facts.facts(workspaceId, ids);
        if (rows.size() != ids.size()) return Map.of();
        var admitted = visibility.permitsShown(workspaceId, rows, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        var outcomes = new HashMap<Long, ActivityOutcomeDTO>();
        var byItem = rows.stream().collect(Collectors.groupingBy(ResultFacts::itemId));
        byItem.forEach((item, group) -> {
            // A partial count would suggest the review found less than it did.
            var review = group.getFirst().reviewId();
            if (!itemIds.contains(item)
                    || !group.stream()
                            .allMatch(row -> row.workspaceId() == workspaceId
                                    && Objects.equals(row.developerId(), readerAccountId)
                                    && row.reviewId().equals(review)
                                    && row.isAdmissibleProof()
                                    && admitted.contains(row.id()))) return;
            group.sort(Comparator.comparing(ResultFacts::recordedAt).thenComparing(ResultFacts::id));
            outcomes.put(
                    item,
                    new ActivityOutcomeDTO(
                            review,
                            group.getLast().recordedAt(),
                            group.stream().map(ResultFacts::id).toList(),
                            group.stream()
                                    .collect(Collectors.groupingBy(
                                            row -> row.outcome().name(), Collectors.summingInt(row -> 1)))));
        });
        return Map.copyOf(outcomes);
    }
}
