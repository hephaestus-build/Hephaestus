package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultValidity;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "result", propagate = false)
public class ResultVisibilityPolicy {

    private final EvidenceAuthorization evidenceAuthorization;
    private final ResultMarkRepository marks;
    private final ReviewPracticeQueries practices;
    private final ResultSourceAuthorization sources;
    private final FreshnessRead freshness;
    private final ResultRepository resultRepository;

    /**
     * The rows a standing may be read off at {@code at}, out of rows the standing reader already selected. Unlike
     * {@link #permitsAt}, a row can be one that a newer result replaced: the reader decides which replaced live run
     * still stands. Every other fence holds at {@code at}: the workspace, recording before {@code at}, no Incorrect
     * mark, and {@link ResultSourceAuthorization#permitsHumanStanding}.
     *
     * <p>A row with current proof must be verifiable under the practice version current at {@code at}. A row
     * recorded before the current result model (evidence version 0) has no proof to verify: it counts only as an
     * earlier review, and the reader marks what it reads as such. Such a row may name no practice version, since the
     * earlier model did not always record one; the reader then says its criteria are unknown. A version it does name
     * must be one of this workspace's versions of the same practice. Nothing admitted here becomes quotable; quotes
     * keep {@link #permitsAt}.
     */
    public Set<UUID> permitsStandingAt(long workspaceId, Collection<ResultFacts> selected, Instant at) {
        var owned = selected.stream()
                .filter(r -> r.workspaceId() == workspaceId && !r.recordedAt().isAfter(at))
                .toList();
        if (owned.isEmpty()) return Set.of();
        var pinned = pinnedVersions(workspaceId, owned);
        var current = practices.meaningKeysAt(
                workspaceId, owned.stream().map(ResultFacts::practiceId).collect(Collectors.toSet()), at);
        var incorrect = incorrectAt(workspaceId, owned, at);
        return sources.permitsHumanStanding(
                workspaceId,
                owned.stream()
                        .filter(r -> !incorrect.contains(r.id()) && current.containsKey(r.practiceId()))
                        .filter(r -> {
                            var version = pin(r, pinned);
                            if (r.migratedHistory()) return r.practiceVersionId() == null || version != null;
                            return version != null
                                    && r.carriesCapturedProof()
                                    && Objects.equals(version.meaningKey(), current.get(r.practiceId()));
                        })
                        .toList());
    }

    /**
     * Runs {@code read} as one read of the workspace, as {@link ResultSourceAuthorization#asOneRead} and
     * {@link ResultFreshness#asOneRead} describe.
     */
    public <T> T asOneRead(long workspaceId, Supplier<T> read) {
        return sources.asOneRead(workspaceId, () -> freshness.asOneRead(workspaceId, read));
    }

    private Set<UUID> incorrectAt(long workspaceId, List<ResultFacts> owned, Instant at) {
        return marks
                .findByWorkspaceIdAndResultIdIn(
                        workspaceId, owned.stream().map(ResultFacts::id).toList())
                .stream()
                .filter(m -> m.getKind() == ResultMarkKind.INCORRECT
                        && !m.getCreatedAt().isAfter(at)
                        && (m.getRemovedAt() == null || m.getRemovedAt().isAfter(at)))
                .map(m -> m.getResultId())
                .collect(Collectors.toSet());
    }

    public Set<UUID> permitsAll(long workspaceId, Collection<ResultFacts> results, SourceUsePurpose purpose) {
        return evidenceAuthorization.permitsAll(workspaceId, eligible(workspaceId, results), purpose);
    }

    /** A new delivery verifies each result's full citations, so it keeps the full records that the policy admits. */
    public Set<UUID> permitsForNewDelivery(long workspaceId, Collection<Result> results, SourceUsePurpose purpose) {
        var admitted = eligible(workspaceId, results.stream().map(Result::facts).toList()).stream()
                .map(ResultFacts::id)
                .collect(Collectors.toSet());
        return evidenceAuthorization.permitsForNewDelivery(
                workspaceId,
                results.stream()
                        .filter(result -> admitted.contains(result.getId()))
                        .toList(),
                purpose);
    }

    public Set<UUID> permitsShown(long workspaceId, Collection<ResultFacts> results, SourceUsePurpose purpose) {
        List<ResultFacts> owned = results.stream()
                .filter(result -> result.workspaceId() == workspaceId)
                .toList();
        Map<Long, PracticeVersionFacts> pinned = pinnedVersions(workspaceId, owned);
        List<ResultFacts> verifiable = owned.stream()
                .filter(result -> result.migratedHistory() || pin(result, pinned) != null)
                .toList();
        return evidenceAuthorization.permitsAll(workspaceId, withoutIncorrect(workspaceId, verifiable), purpose);
    }

    public Set<UUID> permitsHistory(long workspaceId, Collection<ResultFacts> results, SourceUsePurpose purpose) {
        return evidenceAuthorization.permitsAll(
                workspaceId,
                results.stream()
                        .filter(result -> result.workspaceId() == workspaceId)
                        .toList(),
                purpose);
    }

    /**
     * The result's freshness: its sources' freshness, unless the result or its practice says more. The sources'
     * freshness already says when a newer result replaced this one, or when its work is gone or changed.
     */
    public static Freshness freshness(
            ResultFacts result, @Nullable PracticeVersionFacts pinned, PracticeVersionFacts current, Freshness source) {
        if (result.migratedHistory()) return Freshness.recordMissing();
        if (pinned == null || !matches(result, pinned) || !result.carriesCapturedProof())
            return source.validity() instanceof ResultValidity.Old ? source : Freshness.recordMissing();
        return source.checked(pinned.meaningKey(), current.meaningKey());
    }

    private static boolean matches(ResultFacts result, PracticeVersionFacts version) {
        return version.workspaceId() == result.workspaceId()
                && version.practiceId() == result.practiceId()
                && Objects.equals(result.practiceVersionId(), version.id());
    }

    private static @Nullable PracticeVersionFacts pin(ResultFacts result, Map<Long, PracticeVersionFacts> versions) {
        var id = result.practiceVersionId();
        var version = id == null ? null : versions.get(id);
        return version != null && matches(result, version) ? version : null;
    }

    public Set<UUID> permitsAt(long workspaceId, Collection<ResultFacts> rows, SourceUsePurpose purpose, Instant at) {
        var recorded = rows.stream()
                .filter(r -> r.workspaceId() == workspaceId && !r.recordedAt().isAfter(at))
                .toList();
        // A newer result replaced a row when it was recorded. Nothing stores when the work of a row changed or went,
        // so at a past time a row holds until a newer result replaced it.
        var replaced = recorded.isEmpty()
                ? Set.<UUID>of()
                : Set.copyOf(resultRepository.findReplacedIdsAt(
                        workspaceId,
                        recorded.stream().map(ResultFacts::id).distinct().toArray(UUID[]::new),
                        at));
        var owned = recorded.stream().filter(r -> !replaced.contains(r.id())).toList();
        var pinned = pinnedVersions(workspaceId, owned);
        var current = practices.meaningKeysAt(
                workspaceId, owned.stream().map(ResultFacts::practiceId).collect(Collectors.toSet()), at);
        var incorrect = incorrectAt(workspaceId, owned, at);
        return evidenceAuthorization.permitsAll(
                workspaceId,
                owned.stream()
                        .filter(r -> {
                            var version = pin(r, pinned);
                            return !incorrect.contains(r.id())
                                    && version != null
                                    && r.carriesCapturedProof()
                                    && Objects.equals(version.meaningKey(), current.get(r.practiceId()));
                        })
                        .toList(),
                purpose);
    }

    private List<ResultFacts> eligible(long workspaceId, Collection<ResultFacts> results) {
        List<ResultFacts> owned = results.stream()
                .filter(result -> result.workspaceId() == workspaceId)
                .toList();
        if (owned.isEmpty()) {
            return List.of();
        }
        Map<Long, PracticeVersionFacts> pinned = pinnedVersions(workspaceId, owned);
        var current = practices.inUseById(
                workspaceId, owned.stream().map(ResultFacts::practiceId).collect(Collectors.toSet()));
        var sourceStates = freshness.currentness(
                workspaceId, owned.stream().map(ResultFreshness.Claim::of).toList());
        List<ResultFacts> eligible = owned.stream()
                .filter(result -> {
                    PracticeFacts practice = current.get(result.practiceId());
                    // The sources are checked first, so the policy checks only the result and its practice.
                    return practice != null
                            && sourceStates.get(result.id()) == Currentness.CURRENT
                            && freshness(result, pin(result, pinned), practice.current(), Freshness.current(null))
                                            .currentness()
                                    == Currentness.CURRENT;
                })
                .toList();
        return withoutIncorrect(workspaceId, eligible);
    }

    private Map<Long, PracticeVersionFacts> pinnedVersions(long workspaceId, Collection<ResultFacts> results) {
        Set<Long> ids = results.stream()
                .map(ResultFacts::practiceVersionId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        return practices.versions(workspaceId, ids);
    }

    private List<ResultFacts> withoutIncorrect(long workspaceId, List<ResultFacts> results) {
        if (results.isEmpty()) {
            return List.of();
        }
        Set<UUID> incorrect = marks
                .findByWorkspaceIdAndResultIdInAndRemovedAtIsNull(
                        workspaceId, results.stream().map(ResultFacts::id).toList())
                .stream()
                .filter(mark -> mark.getKind() == ResultMarkKind.INCORRECT)
                .map(mark -> mark.getResultId())
                .collect(Collectors.toSet());
        return results.stream()
                .filter(result -> !incorrect.contains(result.id()))
                .toList();
    }
}
