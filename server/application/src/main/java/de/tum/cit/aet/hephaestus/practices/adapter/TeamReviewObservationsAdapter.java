package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamReviewObservations;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.TeamReviewOutputService;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.dto.ReviewResultDTO;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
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
    private final SubmittedVersions versions;

    @Override
    @Transactional(readOnly = true)
    public Optional<Page> read(long workspaceId, UUID reviewId, long accountId, @Nullable String cursor, int size) {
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
