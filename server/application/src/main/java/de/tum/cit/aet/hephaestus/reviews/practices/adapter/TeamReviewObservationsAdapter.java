package de.tum.cit.aet.hephaestus.reviews.practices.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamReviewQueryService;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamReviewQueryService.VersionReview;
import de.tum.cit.aet.hephaestus.reviews.practices.reviewoutput.TeamReviewOutputService;
import de.tum.cit.aet.hephaestus.reviews.practices.reviewoutput.dto.ReviewResultDTO;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamReviewObservations;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The one implementation of the team review observations read: the member route's guarded page, as neutral rows. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamReviewObservationsAdapter implements TeamReviewObservations {
    private final TeamReviewOutputService reviews;
    private final TeamReviewQueryService teamReviews;
    private final SubmittedVersions versions;

    @Override
    @Transactional(readOnly = true)
    public Optional<Page> read(long workspaceId, UUID reviewId, long accountId, @Nullable String cursor, int size) {
        return page(workspaceId, reviewId, accountId, cursor, size);
    }

    /** The guarded page, in the caller's transaction: both reads of this port serve it. */
    private Optional<Page> page(long workspaceId, UUID reviewId, long accountId, @Nullable String cursor, int size) {
        return reviews.page(workspaceId, reviewId, accountId, cursor, size)
                .flatMap(page -> version(workspaceId, page.itemVersion())
                        .map(version -> new Page(
                                reviewId,
                                page.teamId(),
                                version.ref().teamItemId(),
                                version.ref().versionId(),
                                version.sequence(),
                                page.status().name(),
                                page.evidenceAvailable(),
                                page.observations().stream()
                                        .map(TeamReviewObservationsAdapter::observation)
                                        .toList(),
                                page.nextCursor())));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, Latest> latest(long workspaceId, UUID teamId, long accountId, Collection<Long> itemIds) {
        var lastOfVersion = new HashMap<UUID, VersionReview>();
        for (var review : teamReviews.newestOfEachVersion(workspaceId, teamId, accountId)) {
            UUID versionId = parse(review.itemVersion());
            if (versionId != null) lastOfVersion.put(versionId, review);
        }
        var wanted = Set.copyOf(itemIds);
        var reviewed = versions.itemsOf(workspaceId, lastOfVersion.keySet()).entrySet().stream()
                .filter(entry -> wanted.contains(entry.getValue()))
                .map(entry -> new SubmittedVersions.Ref(entry.getValue(), entry.getKey()))
                .toList();
        var sequences = versions.numbers(workspaceId, reviewed);
        // The reviewed versions of each item, the highest first.
        var byItem = reviewed.stream()
                .filter(sequences::containsKey)
                .sorted(Comparator.<SubmittedVersions.Ref, Integer>comparing(sequences::get)
                        .reversed())
                .collect(Collectors.groupingBy(SubmittedVersions.Ref::teamItemId));
        var latest = new HashMap<Long, Latest>();
        // A version whose review the guarded read does not show gives way to the next lower one.
        byItem.forEach((itemId, refs) -> refs.stream()
                .flatMap(ref -> summary(
                        workspaceId,
                        teamId,
                        accountId,
                        itemId,
                        Objects.requireNonNull(lastOfVersion.get(ref.versionId()), "a reviewed version"))
                        .stream())
                .findFirst()
                .ifPresent(summary -> latest.put(itemId, summary)));
        return Map.copyOf(latest);
    }

    /** The review as its guarded read shows it, so it shows nothing more; empty where that read is not of the item. */
    private Optional<Latest> summary(long workspaceId, UUID teamId, long accountId, long itemId, VersionReview review) {
        return page(workspaceId, review.reviewId(), accountId, null, 1)
                .filter(page -> page.teamId().equals(teamId) && page.itemId() == itemId)
                .map(page -> new Latest(
                        page.reviewId(),
                        page.versionId(),
                        page.sequence(),
                        page.status(),
                        page.evidenceAvailable(),
                        review.requestedAt()));
    }

    /** The version that the review read, in any state, or empty when the workspace stores no such version. */
    private Optional<Version> version(long workspaceId, @Nullable String itemVersion) {
        UUID versionId = parse(itemVersion);
        if (versionId == null) return Optional.empty();
        var ref = SubmittedVersions.Ref.of(
                versions.itemsOf(workspaceId, List.of(versionId)).get(versionId), itemVersion);
        if (ref == null) return Optional.empty();
        return Optional.ofNullable(versions.numbers(workspaceId, List.of(ref)).get(ref))
                .map(sequence -> new Version(ref, sequence));
    }

    private static @Nullable UUID parse(@Nullable String itemVersion) {
        if (itemVersion == null) return null;
        try {
            return UUID.fromString(itemVersion);
        } catch (IllegalArgumentException notAVersionId) {
            return null;
        }
    }

    private record Version(SubmittedVersions.Ref ref, int sequence) {}

    private static Observation observation(ReviewResultDTO result) {
        return new Observation(
                result.id(),
                result.practiceSlug(),
                result.practiceName(),
                result.outcome().name(),
                result.summary(),
                result.recordedAt(),
                result.problems().stream()
                        .map(problem ->
                                new Problem(problem.id(), problem.severity().name(), problem.summary()))
                        .toList(),
                result.anchors().stream()
                        .map(anchor -> new Anchor(anchor.versionId(), anchor.snapshotId(), anchor.elementId()))
                        .toList());
    }
}
