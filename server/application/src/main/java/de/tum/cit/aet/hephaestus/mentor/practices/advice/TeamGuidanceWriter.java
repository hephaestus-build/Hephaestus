package de.tum.cit.aet.hephaestus.mentor.practices.advice;

import static de.tum.cit.aet.hephaestus.mentor.practices.spi.TeamGuidanceWrites.Reason.NOT_A_TEAM_RESULT;
import static de.tum.cit.aet.hephaestus.mentor.practices.spi.TeamGuidanceWrites.Reason.NOT_LATEST_DECISION;
import static de.tum.cit.aet.hephaestus.mentor.practices.spi.TeamGuidanceWrites.Reason.NO_SOURCES;
import static de.tum.cit.aet.hephaestus.mentor.practices.spi.TeamGuidanceWrites.Reason.SOURCE_UNAVAILABLE;
import static de.tum.cit.aet.hephaestus.mentor.practices.spi.TeamGuidanceWrites.Reason.TEAM_GONE;

import de.tum.cit.aet.hephaestus.core.redaction.TeamRedactionLock;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.practices.advice.TeamAdviceRepository.EntryRow;
import de.tum.cit.aet.hephaestus.mentor.practices.advice.TeamAdviceSourceRepository.Observed;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.TeamGuidanceWrites;
import de.tum.cit.aet.hephaestus.reviews.practices.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ProblemRepository;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ProjectTeamMembership;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ProjectTeamRecords;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes a project team's guidance in the caller's transaction (TEAM-GUIDANCE § 3.2). The checks refuse in this order:
 * no result source, a team that is gone, a source that is not the team's result of the practice at the version it
 * observed, a source whose evidence is gone, then a decision that is not the latest of its chain. A source that is not
 * the team's result outranks an unavailable one, wherever each stands in the list. A refusal or a stale version writes
 * nothing.
 *
 * <p>The checks read without a lock: the caller holds the team, the source versions and the source results, so none of
 * them changes before the commit. A decision can gain a successor meanwhile; a record is never redacted, so the
 * revision keeps resting on what the team decided until the next seal. Then a revise takes the team redaction lock in
 * shared mode, so a redaction that runs beside it sees its revision or runs after its commit, then the entry row, then
 * inserts. A retire writes no text and takes no redaction lock. The text is stored as given and never logged.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class TeamGuidanceWriter implements TeamGuidanceWrites {
    private final TeamAdviceRepository entries;
    private final TeamAdviceRevisionRepository revisions;
    private final TeamAdviceSourceRepository adviceSources;
    private final ProblemRepository problems;
    private final ProjectTeamMembership teams;
    private final ProjectTeamRecords decisions;
    private final SubmittedVersions versions;
    private final ItemIndexService items;
    private final TeamRedactionLock redaction;

    @Override
    public Optional<Prior> priorForTeam(long workspaceId, UUID teamId, long practiceId) {
        return entries.findEntry(workspaceId, teamId, practiceId)
                .map(TeamGuidanceWriter::entry)
                .filter(entry -> entry.latestRevisionId() != null)
                .map(entry -> new Prior(
                        entry.id(),
                        entry.version(),
                        Objects.requireNonNull(entry.latestNumber()),
                        Objects.requireNonNull(entry.latestRevisionId())));
    }

    @Override
    public Receipt revise(
            long workspaceId, UUID teamId, long practiceId, String text, long seenVersion, Sources sources) {
        if (text.isBlank()) throw new IllegalArgumentException("Team guidance needs text");
        var results = sources.results();
        if (new HashSet<>(results.stream()
                                        .map(s -> s.resultId() + "/" + s.problemId())
                                        .toList())
                                .size()
                        != results.size()
                || new HashSet<>(sources.decisionRecordIds()).size()
                        != sources.decisionRecordIds().size())
            throw new IllegalArgumentException("Team guidance names each source once");
        if (results.isEmpty()) return new Receipt.Refused(NO_SOURCES);
        if (!teams.isStandingTeam(workspaceId, teamId)) return new Receipt.Refused(TEAM_GONE);
        var observed =
                adviceSources
                        .findObserved(
                                workspaceId,
                                results.stream().map(ResultSource::resultId).toList())
                        .stream()
                        .collect(Collectors.toMap(Observed::id, Function.identity()));
        var refusal = refusal(workspaceId, teamId, practiceId, results, observed);
        if (refusal != null) return new Receipt.Refused(refusal);
        if (!decisions
                .latestDecisions(workspaceId, teamId, sources.decisionRecordIds())
                .containsAll(sources.decisionRecordIds())) return new Receipt.Refused(NOT_LATEST_DECISION);

        redaction.share(TeamRedactionLock.Taker.TEAM_GUIDANCE_WRITER);
        var entry = locked(workspaceId, teamId, practiceId);
        if (entry == null) {
            if (seenVersion != 0) return new Receipt.Stale(0);
            UUID created = UUID.randomUUID();
            if (entries.insertFirst(created, workspaceId, teamId, practiceId) == 1)
                entry = new Entry(created, 0, false, null, null);
            else {
                // Another write created the entry after this one read none.
                return new Receipt.Stale(Objects.requireNonNull(locked(workspaceId, teamId, practiceId))
                        .version());
            }
        } else if (entry.version() != seenVersion) return new Receipt.Stale(entry.version());

        // The review that the revision comes from: on the seal path, the sealing review is sealed last.
        var review = observed.values().stream()
                .max(Comparator.comparing((Observed each) -> Objects.requireNonNull(each.sealed()))
                        .thenComparing(Observed::reviewId, Comparator.reverseOrder()))
                .orElseThrow()
                .reviewId();
        Integer latest = entry.latestNumber();
        int number = latest == null ? 1 : latest + 1;
        UUID revision = UUID.randomUUID();
        revisions.insertWritten(revision, workspaceId, teamId, entry.id(), number, text, review, results.size());
        for (int ordinal = 0; ordinal < results.size(); ordinal++) {
            var source = results.get(ordinal);
            var problemId = source.problemId();
            adviceSources.insertSource(
                    workspaceId,
                    teamId,
                    revision,
                    source.resultId(),
                    problemId == null ? "" : problemId.toString(),
                    source.versionId(),
                    ordinal);
        }
        for (var decision : sources.decisionRecordIds())
            adviceSources.insertDecisionSource(workspaceId, teamId, revision, decision);
        entries.markRevised(entry.id(), workspaceId, number);
        return new Receipt.Written(entry.id(), revision, entry.version() + 1);
    }

    @Override
    public Receipt retire(long workspaceId, UUID teamId, long practiceId, RetireReason reason, long seenVersion) {
        if (!teams.isStandingTeam(workspaceId, teamId)) return new Receipt.Refused(TEAM_GONE);
        var entry = locked(workspaceId, teamId, practiceId);
        if (entry == null) return new Receipt.Stale(0);
        if (entry.version() != seenVersion) return new Receipt.Stale(entry.version());
        var latest = Objects.requireNonNull(entry.latestRevisionId(), "a written entry has a revision");
        if (entry.retired()) return new Receipt.Written(entry.id(), latest, entry.version());
        entries.markRetired(entry.id(), workspaceId, reason.name());
        return new Receipt.Written(entry.id(), latest, entry.version() + 1);
    }

    /** The first refusal of the sources, or null. */
    private @Nullable Reason refusal(
            long workspaceId, UUID teamId, long practiceId, List<ResultSource> results, Map<UUID, Observed> observed) {
        var itemRows = items.findAll(
                workspaceId,
                observed.values().stream().map(Observed::itemId).distinct().toList());
        var problemIds = results.stream()
                .map(ResultSource::problemId)
                .filter(Objects::nonNull)
                .toList();
        var problemResults = problemIds.isEmpty()
                ? Map.<UUID, UUID>of()
                : problems.findByWorkspaceIdAndIdIn(workspaceId, problemIds).stream()
                        .collect(Collectors.toMap(Problem::getId, Problem::getResultId));
        boolean unavailable = false;
        List<SubmittedVersions.Ref> refs = new ArrayList<>();
        for (var source : results) {
            var result = observed.get(source.resultId());
            if (result == null) {
                unavailable = true;
                continue;
            }
            var problemId = source.problemId();
            var item = itemRows.get(result.itemId());
            if (!teamId.equals(result.teamId())
                    || result.practiceId() != practiceId
                    || (problemId != null && !source.resultId().equals(problemResults.get(problemId)))
                    || !source.versionId().toString().equals(result.itemVersion())
                    || item == null
                    || item.sourceId() == null) return NOT_A_TEAM_RESULT;
            if (result.sealed() == null) unavailable = true;
            refs.add(new SubmittedVersions.Ref(Objects.requireNonNull(item.sourceId()), source.versionId()));
        }
        var states = versions.states(workspaceId, refs);
        for (var ref : refs) {
            var state = states.get(ref);
            if (state == SubmittedVersions.State.UNKNOWN) return NOT_A_TEAM_RESULT;
            if (state != SubmittedVersions.State.AVAILABLE) unavailable = true;
        }
        return unavailable ? SOURCE_UNAVAILABLE : null;
    }

    /** The entry with its latest revision, its row locked; never a revision. */
    private @Nullable Entry locked(long workspaceId, UUID teamId, long practiceId) {
        return entries.lockEntry(workspaceId, teamId, practiceId)
                .map(TeamGuidanceWriter::entry)
                .orElse(null);
    }

    private static Entry entry(EntryRow row) {
        return new Entry(
                row.getId(),
                row.getVersion(),
                AdviceState.RETIRED.name().equals(row.getState()),
                row.getLatestRevision(),
                row.getRevision());
    }

    private record Entry(
            UUID id,
            long version,
            boolean retired,
            @Nullable Integer latestNumber,
            @Nullable UUID latestRevisionId) {}
}
