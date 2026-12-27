package de.tum.cit.aet.hephaestus.mentor.advice;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentor.advice.TeamAdviceSourceRepository.DecisionRef;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceReads;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFactsQuery;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.api.TeamItemAttribution;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.workspaces.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.spi.ProjectTeamRecords;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Checks the evidence behind feedback that cites an earlier revision. A stale source takes precedence over unavailable evidence. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
// One snapshot: a revision's sources are read before the freeze on their results.
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class TeamGuidanceReader implements TeamGuidanceReads {
    private final ContentAudienceGuard audience;
    private final SubmittedVersions versions;
    private final ItemIndexService items;
    private final ResultFactsQuery results;
    private final TeamItemAttribution attribution;
    private final ProjectTeamRecords decisions;
    private final TeamAdviceRepository entries;
    private final TeamAdviceRevisionRepository revisions;
    private final TeamAdviceSourceRepository sources;
    private final Removals removals;

    @Override
    public State revision(long workspaceId, UUID teamId, UUID revisionId, long readerAccountId) {
        if (!audience.mayReadTeam(workspaceId, teamId, readerAccountId)) return State.MISSING;
        var revision = revisions.findByWorkspaceIdAndTeamIdAndId(workspaceId, teamId, revisionId);
        if (revision.isEmpty()) return State.MISSING;
        return entries.findByIdAndWorkspaceIdAndTeamId(revision.get().getAdviceId(), workspaceId, teamId)
                .map(entry -> read(entry, revision.get(), readerAccountId))
                .orElse(State.MISSING);
    }

    private State read(TeamAdvice entry, TeamAdviceRevision revision, long reader) {
        var basis = bases(revision.getWorkspaceId(), revision.getTeamId(), List.of(revision))
                .get(revision.getId());
        if (basis == null) return State.STALE;
        if (basis.state() != State.READABLE) return basis.state();
        // Guidance rests only on sealed or closed reviews; one with neither never reaches the guard.
        var seals = sources.findReviewSeals(revision.getWorkspaceId(), revision.getId());
        if (seals.size() < basis.resultRefs() || seals.stream().anyMatch(Objects::isNull)) return State.UNAVAILABLE;
        if (basis.reviewIds().stream()
                .anyMatch(review -> !audience.mayReadReview(revision.getWorkspaceId(), review, reader)))
            return State.UNAVAILABLE;
        if (entry.getState() == AdviceState.RETIRED) return State.RETIRED;
        var latest = entry.getLatestRevision();
        if (latest != null && revision.getNumber() < latest) return State.SUPERSEDED;
        return State.READABLE;
    }

    /** Resolves the team's stored basis in batches, then checks availability for each revision. */
    private Map<UUID, Basis> bases(long workspaceId, UUID teamId, Collection<TeamAdviceRevision> revisionsToRead) {
        var revisionIds = revisionsToRead.stream()
                .filter(revision -> revision.getText() != null && revision.getStaleAt() == null)
                .map(TeamAdviceRevision::getId)
                .toList();
        if (revisionIds.isEmpty()) return Map.of();

        var resultRefs = sources.findByWorkspaceIdAndRevisionIdIn(workspaceId, revisionIds);
        var resultsByRevision = resultRefs.stream().collect(Collectors.groupingBy(TeamAdviceSource::getRevisionId));
        var observed = results.facts(
                workspaceId,
                resultRefs.stream()
                        .map(TeamAdviceSource::getResultId)
                        .distinct()
                        .toList());
        var observedById = observed.stream().collect(Collectors.toMap(ResultFacts::id, Function.identity()));
        var itemRows = items.findAll(
                workspaceId,
                observed.stream().map(ResultFacts::itemId).distinct().toList());
        // One answer for every revision of the call: a result that an erasure froze takes its revision with it.
        var frozen = removals.heldInSnapshot(
                Removals.Held.RESULT,
                resultRefs.stream()
                        .map(TeamAdviceSource::getResultId)
                        .distinct()
                        .toList());

        var decisionRefs = sources.findDecisionRefs(workspaceId, teamId, revisionIds);
        var decisionsByRevision = decisionRefs.stream().collect(Collectors.groupingBy(DecisionRef::revisionId));
        var decisionVersions = decisions.decisionVersions(
                workspaceId,
                teamId,
                decisionRefs.stream().map(DecisionRef::decisionId).distinct().toList());
        var decisionItems = versions.itemsOf(workspaceId, List.copyOf(decisionVersions.values()));

        Map<UUID, List<SubmittedVersions.Ref>> byRevision = new HashMap<>();
        for (var revision : revisionsToRead) {
            if (revision.getText() == null || revision.getStaleAt() != null) continue;
            var observedRefs = resultsByRevision.getOrDefault(revision.getId(), List.of());
            if (observedRefs.size() < revision.getSourceCount()) continue;
            if (observedRefs.stream().anyMatch(source -> frozen.contains(source.getResultId()))) continue;
            List<SubmittedVersions.Ref> refs = new ArrayList<>();
            for (var source : observedRefs) {
                var result = observedById.get(source.getResultId());
                var item = result == null ? null : itemRows.get(result.itemId());
                if (item != null && item.kind().isTeamWork()) {
                    var ref = SubmittedVersions.Ref.of(
                            item.sourceId(), source.getVersionId().toString());
                    if (ref != null) refs.add(ref);
                }
            }
            var citedDecisions = decisionsByRevision.getOrDefault(revision.getId(), List.of());
            for (var decision : citedDecisions) {
                var versionId = decisionVersions.get(decision.decisionId());
                if (versionId == null) continue;
                var itemId = decisionItems.get(versionId);
                if (itemId != null) refs.add(new SubmittedVersions.Ref(itemId, versionId));
            }
            if (refs.size() == observedRefs.size() + citedDecisions.size()) byRevision.put(revision.getId(), refs);
        }
        var refs = byRevision.values().stream().flatMap(List::stream).distinct().toList();
        var states = versions.states(workspaceId, refs);
        var allowed = attribution.check(
                workspaceId,
                refs.stream()
                        .filter(ref -> states.get(ref) == SubmittedVersions.State.AVAILABLE)
                        .map(SubmittedVersions.Ref::teamItemId)
                        .distinct()
                        .toList());
        Map<UUID, Basis> checked = new HashMap<>();
        byRevision.forEach((revisionId, cited) -> {
            var evidence = resultsByRevision.getOrDefault(revisionId, List.of());
            var state = State.READABLE;
            if (cited.stream().anyMatch(ref -> states.get(ref) != SubmittedVersions.State.AVAILABLE)) {
                state = State.STALE;
            } else if (cited.stream().anyMatch(ref -> !allowed.allows(workspaceId, ref.teamItemId()))) {
                state = State.UNAVAILABLE;
            }
            var reviewIds = evidence.stream()
                    .map(source -> Objects.requireNonNull(observedById.get(source.getResultId()))
                            .reviewId())
                    .distinct()
                    .toList();
            checked.put(revisionId, new Basis(state, evidence.size(), reviewIds));
        });
        return checked;
    }

    private record Basis(State state, int resultRefs, List<UUID> reviewIds) {}
}
