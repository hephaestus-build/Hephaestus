package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.StoredWorkReads;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PartlyWrittenItems;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.evidence.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewItemCustody;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewItem;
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
 * The checks of other developers that an erasure takes because nothing tells whether they hold the person's change.
 * Their copy record is from before it told who made the change, and the person is an author or a co-author of a
 * stored commit of their work. A check that tells that it could not read the change stays.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class UnattributedChecks {
    private final StoredWorkReads stored;
    private final CheckRepository checks;
    private final ReviewItemRepository assignments;
    private final ReviewItemCustody custodies;
    private final EvidenceRepository evidence;
    private final CheckWorkRefusals refusals;

    /** Migrated history is not among them: an erasure clears its text and keeps the rest. */
    @Transactional(readOnly = true)
    public Set<UUID> of(PersonScope person) {
        Set<UUID> found = new HashSet<>();
        for (var owner : stored.contributors())
            owner.itemsPartlyWrittenBy(person).forEach((workspaceId, items) -> {
                for (var chunk : CheckSourceAuthorization.chunks(List.copyOf(items)))
                    for (var ids : CheckSourceAuthorization.chunks(checks.findIdsOfItems(workspaceId, chunk)))
                        couldRead(owner, workspaceId, withoutMakers(workspaceId, ids))
                                .forEach(found::add);
            });
        return Set.copyOf(found);
    }

    /** Those whose review items do not all tell who made the change, or that have none. */
    private List<UUID> withoutMakers(long workspaceId, List<UUID> ids) {
        var rows = checks.ordered(workspaceId, ids);
        var members = assignments.findByWorkspaceIdAndReviewIdIn(
                workspaceId, rows.stream().map(r -> r.getReviewId()).distinct().toList());
        var custody = custodies.custodies(workspaceId, members);
        return rows.stream()
                .filter(r -> {
                    var retained = custody.get(new ReviewItem.Id(r.getReviewId(), r.getPracticeId(), r.getItemId()));
                    return retained == null || !retained.tellsWhoMadeTheChange();
                })
                .map(r -> r.getId())
                .toList();
    }

    private List<UUID> couldRead(PartlyWrittenItems owner, long workspaceId, List<UUID> ids) {
        if (ids.isEmpty()) return List.of();
        var facts = checks.ordered(workspaceId, ids).stream()
                .map(check -> check.facts())
                .toList();
        Map<UUID, List<EvidenceRepository.ProblemQuote>> quotes = evidence.findProblemQuotes(workspaceId, ids).stream()
                .collect(Collectors.groupingBy(EvidenceRepository.ProblemQuote::checkId));
        var declared = refusals.declaredSources(workspaceId, versions(facts));
        var reads = new CheckWorkRefusals.SourceReads() {
            @Override
            public List<EvidenceRepository.ProblemQuote> problemQuotes(CheckFacts check) {
                return quotes.getOrDefault(check.id(), List.of());
            }

            @Override
            public Optional<Set<SourceKind>> declaredSources(CheckFacts check) {
                var version = check.practiceVersionId();
                return version == null ? Optional.empty() : declared.getOrDefault(version, Optional.empty());
            }
        };
        return facts.stream()
                .filter(check -> CheckWorkRefusals.couldReadPart(owner, check, reads))
                .map(CheckFacts::id)
                .toList();
    }

    private static Set<Long> versions(Collection<CheckFacts> facts) {
        return facts.stream()
                .map(CheckFacts::practiceVersionId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }
}
