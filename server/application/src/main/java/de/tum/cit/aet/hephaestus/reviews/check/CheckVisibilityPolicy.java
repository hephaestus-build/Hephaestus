package de.tum.cit.aet.hephaestus.reviews.check;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.reviews.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckValidity;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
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
@NamedInterface(name = "check", propagate = false)
public class CheckVisibilityPolicy {

    private final EvidenceAuthorization evidenceAuthorization;
    private final CheckMarkRepository marks;
    private final ReviewPracticeQueries practices;
    private final CheckSourceAuthorization sources;
    private final FreshnessRead freshness;
    private final CheckRepository checkRepository;

    /**
     * The rows a standing may be read off at {@code at}, out of rows the standing reader already selected. Unlike
     * {@link #permitsAt}, a row can be one that a newer check replaced: the reader decides which replaced live run
     * still stands. Every other fence holds at {@code at}: the workspace, recording before {@code at}, no Incorrect
     * mark, and {@link CheckSourceAuthorization#permitsHumanStanding}.
     *
     * <p>A row with current proof must be verifiable under the practice version current at {@code at}. A row
     * recorded before the current check model (evidence version 0) has no proof to verify: it counts only as an
     * earlier review, and the reader marks what it reads as such. Such a row may name no practice version, since the
     * earlier model did not always record one; the reader then says its criteria are unknown. A version it does name
     * must be one of this workspace's versions of the same practice. Nothing admitted here becomes quotable; quotes
     * keep {@link #permitsAt}.
     */
    public Set<UUID> permitsStandingAt(long workspaceId, Collection<CheckFacts> selected, Instant at) {
        var owned = selected.stream()
                .filter(r -> r.workspaceId() == workspaceId && !r.recordedAt().isAfter(at))
                .toList();
        if (owned.isEmpty()) return Set.of();
        var pinned = pinnedVersions(workspaceId, owned);
        var current = practices.meaningKeysAt(
                workspaceId, owned.stream().map(CheckFacts::practiceId).collect(Collectors.toSet()), at);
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
     * Runs {@code read} as one read of the workspace, as {@link CheckSourceAuthorization#asOneRead} and
     * {@link CheckFreshness#asOneRead} describe.
     */
    public <T> T asOneRead(long workspaceId, Supplier<T> read) {
        return sources.asOneRead(workspaceId, () -> freshness.asOneRead(workspaceId, read));
    }

    private Set<UUID> incorrectAt(long workspaceId, List<CheckFacts> owned, Instant at) {
        return marks
                .findByWorkspaceIdAndCheckIdIn(
                        workspaceId, owned.stream().map(CheckFacts::id).toList())
                .stream()
                .filter(m -> m.getKind() == CheckMarkKind.INCORRECT
                        && !m.getCreatedAt().isAfter(at)
                        && (m.getRemovedAt() == null || m.getRemovedAt().isAfter(at)))
                .map(m -> m.getCheckId())
                .collect(Collectors.toSet());
    }

    public Set<UUID> permitsAll(long workspaceId, Collection<CheckFacts> checks, SourceUsePurpose purpose) {
        return evidenceAuthorization.permitsAll(workspaceId, eligible(workspaceId, checks), purpose);
    }

    /** A new delivery verifies each check's full citations, so it keeps the full records that the policy admits. */
    public Set<UUID> permitsForNewDelivery(long workspaceId, Collection<ReviewCheck> checks, SourceUsePurpose purpose) {
        var admitted = eligible(
                        workspaceId, checks.stream().map(ReviewCheck::facts).toList())
                .stream()
                .map(CheckFacts::id)
                .collect(Collectors.toSet());
        return evidenceAuthorization.permitsForNewDelivery(
                workspaceId,
                checks.stream()
                        .filter(check -> admitted.contains(check.getId()))
                        .toList(),
                purpose);
    }

    public Set<UUID> permitsShown(long workspaceId, Collection<CheckFacts> checks, SourceUsePurpose purpose) {
        List<CheckFacts> owned = checks.stream()
                .filter(check -> check.workspaceId() == workspaceId)
                .toList();
        Map<Long, PracticeVersionFacts> pinned = pinnedVersions(workspaceId, owned);
        List<CheckFacts> verifiable = owned.stream()
                .filter(check -> check.migratedHistory() || pin(check, pinned) != null)
                .toList();
        return evidenceAuthorization.permitsAll(workspaceId, withoutIncorrect(workspaceId, verifiable), purpose);
    }

    public Set<UUID> permitsHistory(long workspaceId, Collection<CheckFacts> checks, SourceUsePurpose purpose) {
        return evidenceAuthorization.permitsAll(
                workspaceId,
                checks.stream()
                        .filter(check -> check.workspaceId() == workspaceId)
                        .toList(),
                purpose);
    }

    /**
     * The check's freshness: its sources' freshness, unless the check or its practice says more. The sources'
     * freshness already says when a newer check replaced this one, or when its work is gone or changed.
     */
    public static Freshness freshness(
            CheckFacts check, @Nullable PracticeVersionFacts pinned, PracticeVersionFacts current, Freshness source) {
        if (check.migratedHistory()) return Freshness.recordMissing();
        if (pinned == null || !matches(check, pinned) || !check.carriesCapturedProof())
            return source.validity() instanceof CheckValidity.Old ? source : Freshness.recordMissing();
        return source.checked(pinned.meaningKey(), current.meaningKey());
    }

    private static boolean matches(CheckFacts check, PracticeVersionFacts version) {
        return version.workspaceId() == check.workspaceId()
                && version.practiceId() == check.practiceId()
                && Objects.equals(check.practiceVersionId(), version.id());
    }

    private static @Nullable PracticeVersionFacts pin(CheckFacts check, Map<Long, PracticeVersionFacts> versions) {
        var id = check.practiceVersionId();
        var version = id == null ? null : versions.get(id);
        return version != null && matches(check, version) ? version : null;
    }

    public Set<UUID> permitsAt(long workspaceId, Collection<CheckFacts> rows, SourceUsePurpose purpose, Instant at) {
        var recorded = rows.stream()
                .filter(r -> r.workspaceId() == workspaceId && !r.recordedAt().isAfter(at))
                .toList();
        // A newer check replaced a row when it was recorded. Nothing stores when the work of a row changed or went,
        // so at a past time a row holds until a newer check replaced it.
        var replaced = recorded.isEmpty()
                ? Set.<UUID>of()
                : Set.copyOf(checkRepository.findReplacedIdsAt(
                        workspaceId,
                        recorded.stream().map(CheckFacts::id).distinct().toArray(UUID[]::new),
                        at));
        var owned = recorded.stream().filter(r -> !replaced.contains(r.id())).toList();
        var pinned = pinnedVersions(workspaceId, owned);
        var current = practices.meaningKeysAt(
                workspaceId, owned.stream().map(CheckFacts::practiceId).collect(Collectors.toSet()), at);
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

    private List<CheckFacts> eligible(long workspaceId, Collection<CheckFacts> checks) {
        List<CheckFacts> owned = checks.stream()
                .filter(check -> check.workspaceId() == workspaceId)
                .toList();
        if (owned.isEmpty()) {
            return List.of();
        }
        Map<Long, PracticeVersionFacts> pinned = pinnedVersions(workspaceId, owned);
        var current = practices.inUseById(
                workspaceId, owned.stream().map(CheckFacts::practiceId).collect(Collectors.toSet()));
        var sourceStates = freshness.currentness(
                workspaceId, owned.stream().map(CheckFreshness.Claim::of).toList());
        List<CheckFacts> eligible = owned.stream()
                .filter(check -> {
                    PracticeFacts practice = current.get(check.practiceId());
                    // The sources are checked first, so the policy checks only the check and its practice.
                    return practice != null
                            && sourceStates.get(check.id()) == Currentness.CURRENT
                            && freshness(check, pin(check, pinned), practice.current(), Freshness.current(null))
                                            .currentness()
                                    == Currentness.CURRENT;
                })
                .toList();
        return withoutIncorrect(workspaceId, eligible);
    }

    private Map<Long, PracticeVersionFacts> pinnedVersions(long workspaceId, Collection<CheckFacts> checks) {
        Set<Long> ids = checks.stream()
                .map(CheckFacts::practiceVersionId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        return practices.versions(workspaceId, ids);
    }

    private List<CheckFacts> withoutIncorrect(long workspaceId, List<CheckFacts> checks) {
        if (checks.isEmpty()) {
            return List.of();
        }
        Set<UUID> incorrect = marks
                .findByWorkspaceIdAndCheckIdInAndRemovedAtIsNull(
                        workspaceId, checks.stream().map(CheckFacts::id).toList())
                .stream()
                .filter(mark -> mark.getKind() == CheckMarkKind.INCORRECT)
                .map(mark -> mark.getCheckId())
                .collect(Collectors.toSet());
        return checks.stream().filter(check -> !incorrect.contains(check.id())).toList();
    }
}
