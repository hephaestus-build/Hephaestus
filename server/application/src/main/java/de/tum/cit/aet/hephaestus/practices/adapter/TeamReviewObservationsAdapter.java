package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamReviewObservations;
import de.tum.cit.aet.hephaestus.practices.review.TeamReviewQueryService;
import de.tum.cit.aet.hephaestus.practices.review.TeamReviewQueryService.VersionReview;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.TeamReviewOutputService;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.dto.ReviewResultDTO;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BinaryOperator;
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
    private static final BinaryOperator<VersionReview> NEWER = BinaryOperator.maxBy(
            Comparator.comparing(VersionReview::requestedAt).thenComparing(VersionReview::reviewId));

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
    public Map<Long, Newest> newest(long workspaceId, UUID teamId, long accountId) {
        var byVersion = new HashMap<UUID, VersionReview>();
        for (var review : teamReviews.newestOfEachVersion(workspaceId, teamId, accountId)) {
            UUID versionId = parse(review.itemVersion());
            if (versionId != null) byVersion.put(versionId, review);
        }
        var items = versions.itemsOf(workspaceId, byVersion.keySet());
        var byItem = new HashMap<Long, VersionReview>();
        byVersion.forEach((versionId, review) -> {
            Long item = items.get(versionId);
            if (item != null) byItem.merge(item, review, NEWER);
        });
        // Each summary comes from the review read's guarded page, so it shows what that read shows and nothing more.
        return byItem.entrySet().stream()
                .flatMap(entry -> page(workspaceId, entry.getValue().reviewId(), accountId, null, 1)
                        .filter(page -> page.teamId().equals(teamId) && page.itemId() == entry.getKey())
                        .map(page -> Map.entry(
                                entry.getKey(),
                                new Newest(
                                        page.reviewId(),
                                        page.versionId(),
                                        page.sequence(),
                                        page.status(),
                                        page.evidenceAvailable(),
                                        entry.getValue().requestedAt())))
                        .stream())
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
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
