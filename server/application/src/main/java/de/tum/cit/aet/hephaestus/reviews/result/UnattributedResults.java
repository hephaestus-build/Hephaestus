package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemCustody;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.PartlyWrittenItems;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The results of other developers that an erasure takes because nothing tells whether they hold the person's change.
 * Their copy record is from before it told who made the change, and the person is an author or a co-author of a
 * stored commit of their work. A result that tells that it could not read the change stays.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class UnattributedResults {
    private final List<PartlyWrittenItems> access;
    private final ResultRepository results;
    private final ReviewItemRepository assignments;
    private final ReviewItemCustody custodies;
    private final ProblemRepository problems;
    private final ResultWorkRefusals refusals;

    /** Migrated history is not among them: an erasure clears its text and keeps the rest. */
    @Transactional(readOnly = true)
    public Set<UUID> of(PersonScope person) {
        Set<UUID> found = new HashSet<>();
        for (var owner : access)
            owner.itemsPartlyWrittenBy(person).forEach((workspaceId, items) -> {
                for (var chunk : ResultSourceAuthorization.chunks(List.copyOf(items)))
                    for (var ids : ResultSourceAuthorization.chunks(results.findIdsOfItems(workspaceId, chunk)))
                        couldRead(owner, workspaceId, withoutMakers(workspaceId, ids))
                                .forEach(found::add);
            });
        return Set.copyOf(found);
    }

    /** Those whose review items do not all tell who made the change, or that have none. */
    private List<UUID> withoutMakers(long workspaceId, List<UUID> ids) {
        var members =
                assignments.findByWorkspaceIdAndResultIdInOrderByReviewIdAscPracticeIdAscItemIdAsc(workspaceId, ids);
        var custody = custodies.custodies(workspaceId, members);
        Map<UUID, List<ReviewItem>> byResult =
                members.stream().collect(Collectors.groupingBy(m -> Objects.requireNonNull(m.getResultId())));
        return ids.stream()
                .filter(id -> {
                    var retained = byResult.getOrDefault(id, List.of());
                    return retained.isEmpty()
                            || retained.stream()
                                    .map(m -> custody.get(ReviewItemCustody.id(m)))
                                    .anyMatch(each -> each == null || !each.tellsWhoMadeTheChange());
                })
                .toList();
    }

    private List<UUID> couldRead(PartlyWrittenItems owner, long workspaceId, List<UUID> ids) {
        if (ids.isEmpty()) return List.of();
        var facts = results.ordered(workspaceId, ids).stream()
                .map(result -> result.facts())
                .toList();
        Map<UUID, List<Problem>> children =
                problems.findByWorkspaceIdAndResultIdInOrderByResultIdAscPositionAsc(workspaceId, ids).stream()
                        .collect(Collectors.groupingBy(Problem::getResultId));
        var declared = refusals.declaredSources(workspaceId, versions(facts));
        var reads = new ResultWorkRefusals.SourceReads() {
            @Override
            public List<Problem> problems(ResultFacts result) {
                return children.getOrDefault(result.id(), List.of());
            }

            @Override
            public Optional<Set<SourceKind>> declaredSources(ResultFacts result) {
                var version = result.practiceVersionId();
                return version == null ? Optional.empty() : declared.getOrDefault(version, Optional.empty());
            }
        };
        return facts.stream()
                .filter(result -> ResultWorkRefusals.couldReadPart(owner, result, reads))
                .map(ResultFacts::id)
                .toList();
    }

    private static Set<Long> versions(Collection<ResultFacts> facts) {
        return facts.stream()
                .map(ResultFacts::practiceVersionId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }
}
