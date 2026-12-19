package de.tum.cit.aet.hephaestus.mentor.practices.advice;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonResultSuppression;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.practices.advice.TeamAdviceSourceRepository.DecisionRef;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.TeamGuidanceReads;
import de.tum.cit.aet.hephaestus.reviews.practices.model.Result;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultRepository;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integration.core.api.TeamItemAttribution;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ProjectTeamRecords;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads a project team's guidance for one member (TEAM-GUIDANCE § 7). The checks run in a fixed order, and only the
 * last one hands out the text:
 *
 * <ol>
 *   <li>a reader whom {@link ContentAudienceGuard#mayReadTeam} refuses finds nothing;
 *   <li>a revision whose text is gone, whose sources are not all there or are frozen for erasure, or that rests on a
 *       version that ended or is past its expiry date is stale;
 *   <li>a revision that rests on a suppressed source is unavailable to every reader;
 *   <li>a revision that rests on a review with neither a seal nor a close is unavailable to every reader, before the
 *       guard is asked;
 *   <li>a revision that rests on a review the reader may not read is unavailable to that reader;
 *   <li>a retired entry, or an older revision than the latest, reads as such.
 * </ol>
 *
 * A current member reads the team's whole history, including revisions written before they joined.
 * Stale comes before unavailable, so a reader who may not read a source review learns no more than that the guidance
 * went stale.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
// One snapshot: a revision's sources are read before the freeze on their results.
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class TeamGuidanceReader implements TeamGuidanceReads {
    private final ContentAudienceGuard audience;
    private final SubmittedVersions versions;
    private final ItemIndexService items;
    private final ResultRepository results;
    private final TeamItemAttribution attribution;
    private final ProjectTeamRecords decisions;
    private final TeamAdviceRepository entries;
    private final TeamAdviceRevisionRepository revisions;
    private final TeamAdviceSourceRepository sources;
    private final PersonResultSuppression freezes;

    @Override
    public Optional<TeamGuidance> current(long workspaceId, UUID teamId, long practiceId, long readerAccountId) {
        if (!audience.mayReadTeam(workspaceId, teamId, readerAccountId)) return Optional.empty();
        return entries.findByWorkspaceIdAndTeamIdAndPracticeId(workspaceId, teamId, practiceId)
                .flatMap(entry -> Optional.ofNullable(entry.getLatestRevision())
                        .flatMap(number ->
                                revisions.findByWorkspaceIdAndAdviceIdAndNumber(workspaceId, entry.getId(), number))
                        .map(revision -> read(entry, revision, readerAccountId)));
    }

    @Override
    public TeamGuidance revision(long workspaceId, UUID teamId, UUID revisionId, long readerAccountId) {
        if (!audience.mayReadTeam(workspaceId, teamId, readerAccountId)) return TeamGuidance.missing();
        var revision = revisions.findByWorkspaceIdAndTeamIdAndId(workspaceId, teamId, revisionId);
        if (revision.isEmpty()) return TeamGuidance.missing();
        return entries.findByIdAndWorkspaceIdAndTeamId(revision.get().getAdviceId(), workspaceId, teamId)
                .map(entry -> read(entry, revision.get(), readerAccountId))
                .orElseGet(TeamGuidance::missing);
    }

    @Override
    public List<TeamGuidanceSince> currentForTeam(long workspaceId, UUID teamId) {
        List<CurrentRevision> latest = new ArrayList<>();
        for (var entry : entries.findByWorkspaceIdAndTeamIdOrderByPracticeIdAsc(workspaceId, teamId)) {
            var number = entry.getLatestRevision();
            if (entry.getState() == AdviceState.RETIRED || number == null) continue;
            revisions
                    .findByWorkspaceIdAndAdviceIdAndNumber(workspaceId, entry.getId(), number)
                    .ifPresent(revision -> latest.add(new CurrentRevision(entry, revision)));
        }
        var basis = bases(
                workspaceId,
                teamId,
                latest.stream().map(CurrentRevision::revision).toList());
        List<TeamGuidanceSince> current = new ArrayList<>();
        for (var pair : latest) {
            var revision = pair.revision();
            var read = basis.get(revision.getId());
            if (read == null || read.state() != State.READABLE) continue;
            var seals = sources.findReviewSeals(workspaceId, revision.getId());
            // A result deleted after the stale check takes its seal along, so a missing seal keeps the revision out.
            if (seals.size() < read.resultRefs() || seals.stream().anyMatch(Objects::isNull)) continue;
            var earliestSeal = seals.stream()
                    .filter(Objects::nonNull)
                    .min(Instant::compareTo)
                    .orElseThrow();
            current.add(new TeamGuidanceSince(
                    pair.entry().getId(),
                    revision.getId(),
                    pair.entry().getPracticeId(),
                    Objects.requireNonNull(revision.getText()),
                    revision.getWrittenAt(),
                    earliestSeal));
        }
        return current;
    }

    private TeamGuidance read(TeamAdvice entry, TeamAdviceRevision revision, long reader) {
        var basis = bases(revision.getWorkspaceId(), revision.getTeamId(), List.of(revision))
                .get(revision.getId());
        if (basis == null) return view(entry, revision, State.STALE);
        if (basis.state() != State.READABLE) return view(entry, revision, basis.state());
        // Guidance rests only on sealed or closed reviews; one with neither never reaches the guard.
        var seals = sources.findReviewSeals(revision.getWorkspaceId(), revision.getId());
        if (seals.size() < basis.resultRefs() || seals.stream().anyMatch(Objects::isNull))
            return view(entry, revision, State.UNAVAILABLE);
        if (basis.reviewIds().stream()
                .anyMatch(review -> !audience.mayReadReview(revision.getWorkspaceId(), review, reader)))
            return view(entry, revision, State.UNAVAILABLE);
        if (entry.getState() == AdviceState.RETIRED) return view(entry, revision, State.RETIRED);
        var latest = entry.getLatestRevision();
        if (latest != null && revision.getNumber() < latest) return view(entry, revision, State.SUPERSEDED);
        return new TeamGuidance(
                entry.getId(),
                revision.getId(),
                revision.getNumber(),
                State.READABLE,
                revision.getText(),
                revision.getWrittenAt());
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
        var observed = results.findByWorkspaceIdAndIdIn(
                workspaceId,
                resultRefs.stream()
                        .map(TeamAdviceSource::getResultId)
                        .distinct()
                        .toList());
        var observedById = observed.stream().collect(Collectors.toMap(Result::getId, Function.identity()));
        var itemRows = items.findAll(
                workspaceId, observed.stream().map(Result::getItemId).distinct().toList());
        // One answer for every revision of the call: a result that an erasure froze takes its revision with it.
        var frozen = freezes.suppressedResultsInSnapshot(resultRefs.stream()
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
                var item = result == null ? null : itemRows.get(result.getItemId());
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
                            .getReviewId())
                    .distinct()
                    .toList();
            checked.put(revisionId, new Basis(state, evidence.size(), reviewIds));
        });
        return checked;
    }

    private record CurrentRevision(TeamAdvice entry, TeamAdviceRevision revision) {}

    private record Basis(State state, int resultRefs, List<UUID> reviewIds) {}

    private static TeamGuidance view(TeamAdvice entry, TeamAdviceRevision revision, State state) {
        return new TeamGuidance(entry.getId(), revision.getId(), revision.getNumber(), state, null, null);
    }
}
