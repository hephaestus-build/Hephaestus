package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.adapter.TeamDecisionReferencesRepository.Candidate;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.workspaces.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamDecisionReferences;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The one implementation of the team decision references: practices owns the problems, their results and their
 * reviews. Each check reads now, so a stored citation reads only through a problem that a first decision could cite.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
class TeamDecisionReferencesAdapter implements TeamDecisionReferences {
    /** The producers that seal a team review: the team mentor, and observations only (ADR 0162). */
    private static final Set<FeedbackProducer> TEAM_SEALS =
            Set.of(FeedbackProducer.TEAM, FeedbackProducer.OBSERVATIONS);

    private final TeamDecisionReferencesRepository references;
    private final ContentAudienceGuard guard;
    private final ItemIndexService items;
    private final SubmittedVersions versions;
    private final Removals removals;
    private final SourceSuppressions sourceSuppressions;

    @Override
    public Optional<Citation> cite(long workspaceId, UUID teamId, UUID problemId, long accountId) {
        return citable(workspaceId, references.findOfProblem(workspaceId, teamId, problemId, TEAM_SEALS), accountId)
                .stream()
                .findFirst()
                .map(cited -> new Citation(
                        cited.version().teamItemId(),
                        cited.version().versionId(),
                        cited.candidate().result().getPracticeId(),
                        cited.candidate().identity()));
    }

    @Override
    public Map<StoredRef, ReadableProblem> resolve(
            long workspaceId, UUID teamId, List<StoredRef> refs, long accountId) {
        if (refs.isEmpty()) return Map.of();
        var asked = Set.copyOf(refs);
        var candidates = references.findOnVersions(
                workspaceId,
                teamId,
                asked.stream().map(ref -> ref.versionId().toString()).distinct().toList(),
                asked.stream().map(StoredRef::problemIdentity).distinct().toList(),
                TEAM_SEALS);
        var readable = new HashMap<StoredRef, ReadableProblem>();
        // The newest observation of a stored citation answers it.
        for (var cited : citable(workspaceId, candidates, accountId)) {
            var candidate = cited.candidate();
            var ref = new StoredRef(
                    cited.version().versionId(), candidate.result().getPracticeId(), candidate.identity());
            if (asked.contains(ref))
                readable.putIfAbsent(
                        ref, new ReadableProblem(candidate.problemId(), candidate.summary(), ref.practiceId()));
        }
        return Map.copyOf(readable);
    }

    /**
     * The candidates, in their order, whose result is admissible as proof and not frozen by an erasure, whose team item
     * names no restricted submitter, whose version is available, and whose observation and producing review the account
     * may read.
     */
    private List<Cited> citable(long workspaceId, List<Candidate> candidates, long accountId) {
        // An active erasure deletes a frozen result in a later step than the rows that name its people (#5223), so
        // until then its problem's summary may carry the words of a person it erases.
        var frozen = removals.held(
                Removals.Held.RESULT,
                candidates.stream()
                        .map(candidate -> candidate.result().getId())
                        .distinct()
                        .toList());
        var admissible = candidates.stream()
                .filter(candidate -> candidate.result().isAdmissibleProof())
                .filter(candidate -> !frozen.contains(candidate.result().getId()))
                .toList();
        if (admissible.isEmpty()) return List.of();
        var itemRows = items.findAll(
                workspaceId,
                admissible.stream()
                        .map(candidate -> candidate.result().getItemId())
                        .distinct()
                        .toList());
        List<Cited> placed = new ArrayList<>();
        Map<String, Set<Long>> sources = new HashMap<>();
        for (var candidate : admissible) {
            var item = itemRows.get(candidate.result().getItemId());
            if (item == null || !item.kind().isTeamWork()) continue;
            var version =
                    SubmittedVersions.Ref.of(item.sourceId(), candidate.result().getItemVersion());
            if (version == null) continue;
            placed.add(new Cited(candidate, version, item.kind().value()));
            sources.computeIfAbsent(item.kind().value(), kind -> new HashSet<>())
                    .add(version.teamItemId());
        }
        if (placed.isEmpty()) return List.of();
        // A problem's summary enters a model's context. The source of a team item is the item: a restricted submitter
        // of any version withholds it, and so does a kind that no owner attributes. One read for each kind.
        Map<String, Set<Long>> suppressed = new HashMap<>();
        sources.forEach((kind, ids) -> suppressed.put(kind, sourceSuppressions.suppressed(workspaceId, kind, ids)));
        placed.removeIf(cited -> suppressed
                .getOrDefault(cited.kind(), Set.of())
                .contains(cited.version().teamItemId()));
        if (placed.isEmpty()) return List.of();
        var states =
                versions.states(workspaceId, placed.stream().map(Cited::version).toList());
        var observations = new HashSet<>(guard.readableObservations(
                workspaceId,
                placed.stream().map(cited -> cited.candidate().result().getId()).toList(),
                accountId));
        var reviews = new HashMap<UUID, Boolean>();
        return placed.stream()
                .filter(cited -> states.get(cited.version()) == SubmittedVersions.State.AVAILABLE)
                .filter(cited ->
                        observations.contains(cited.candidate().result().getId()))
                .filter(cited -> reviews.computeIfAbsent(
                        cited.candidate().reviewId(), review -> guard.mayReadReview(workspaceId, review, accountId)))
                .toList();
    }

    private record Cited(Candidate candidate, SubmittedVersions.Ref version, String kind) {}
}
