package de.tum.cit.aet.hephaestus.practices.advice;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonResultSuppression;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.integration.core.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.result.ResultRepository;
import de.tum.cit.aet.hephaestus.practices.spi.TeamGuidanceReads;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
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
 *   <li>a revision whose text is gone, whose sources went or are frozen for erasure, or that rests on a version
 *       that ended or is past its expiry date is stale;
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
        List<TeamGuidanceSince> current = new ArrayList<>();
        for (var entry : entries.findByWorkspaceIdAndTeamIdOrderByPracticeIdAsc(workspaceId, teamId)) {
            var number = entry.getLatestRevision();
            if (entry.getState() == AdviceState.RETIRED || number == null) continue;
            var revision = revisions.findByWorkspaceIdAndAdviceIdAndNumber(workspaceId, entry.getId(), number);
            if (revision.isEmpty()) continue;
            var sourcesOf = sources.findByWorkspaceIdAndRevisionIdOrderByOrdinalAsc(
                    workspaceId, revision.get().getId());
            var observed = results.findByWorkspaceIdAndIdIn(
                    workspaceId,
                    sourcesOf.stream().map(TeamAdviceSource::getResultId).toList());
            if (stale(revision.get(), sourcesOf, observed)) continue;
            var seals = sources.findReviewSeals(workspaceId, revision.get().getId());
            // A result deleted after the stale check takes its seal along, so a missing seal keeps the revision out.
            if (seals.size() < sourcesOf.size() || seals.stream().anyMatch(Objects::isNull)) continue;
            var earliestSeal = seals.stream()
                    .filter(Objects::nonNull)
                    .min(Instant::compareTo)
                    .orElseThrow();
            current.add(new TeamGuidanceSince(
                    entry.getId(),
                    revision.get().getId(),
                    entry.getPracticeId(),
                    Objects.requireNonNull(revision.get().getText()),
                    revision.get().getWrittenAt(),
                    earliestSeal));
        }
        return current;
    }

    private TeamGuidance read(TeamAdvice entry, TeamAdviceRevision revision, long reader) {
        var sourcesOf =
                sources.findByWorkspaceIdAndRevisionIdOrderByOrdinalAsc(revision.getWorkspaceId(), revision.getId());
        var observed = results.findByWorkspaceIdAndIdIn(
                revision.getWorkspaceId(),
                sourcesOf.stream().map(TeamAdviceSource::getResultId).toList());
        if (stale(revision, sourcesOf, observed)) return view(entry, revision, State.STALE);
        // Guidance rests only on sealed or closed reviews; one with neither never reaches the guard.
        var seals = sources.findReviewSeals(revision.getWorkspaceId(), revision.getId());
        if (seals.size() < sourcesOf.size() || seals.stream().anyMatch(Objects::isNull))
            return view(entry, revision, State.UNAVAILABLE);
        if (observed.stream()
                .map(Result::getReviewId)
                .distinct()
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

    /** Whether the revision no longer holds evidence that stands: no text, a lost source, or an ended version. */
    private boolean stale(TeamAdviceRevision revision, List<TeamAdviceSource> sourcesOf, List<Result> observed) {
        if (revision.getText() == null || revision.getStaleAt() != null) return true;
        // Several sources may cite problems of one result, so a lost result shows in the loop, not in a count.
        if (sourcesOf.size() < revision.getSourceCount()) return true;
        if (!freezes.suppressedResultsInSnapshot(
                        sourcesOf.stream().map(TeamAdviceSource::getResultId).toList())
                .isEmpty()) return true;
        var itemRows = items.findAll(
                revision.getWorkspaceId(),
                observed.stream().map(Result::getItemId).distinct().toList());
        List<SubmittedVersions.Ref> refs = new ArrayList<>();
        for (var source : sourcesOf) {
            var result = observed.stream()
                    .filter(each -> each.getId().equals(source.getResultId()))
                    .findFirst();
            var item = result.map(each -> itemRows.get(each.getItemId())).orElse(null);
            var ref = item == null
                    ? null
                    : SubmittedVersions.Ref.of(
                            item.sourceId(), source.getVersionId().toString());
            if (ref == null) return true;
            refs.add(ref);
        }
        var states = versions.states(revision.getWorkspaceId(), refs);
        return refs.stream().anyMatch(ref -> states.get(ref) != SubmittedVersions.State.AVAILABLE);
    }

    private static TeamGuidance view(TeamAdvice entry, TeamAdviceRevision revision, State state) {
        return new TeamGuidance(entry.getId(), revision.getId(), revision.getNumber(), state, null, null);
    }
}
