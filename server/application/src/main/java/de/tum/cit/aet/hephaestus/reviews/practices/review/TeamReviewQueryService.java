package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamReviewHistoryRepository.HistoryRow;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ContentAudienceGuard;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * The reviews of a team project, as its current members read them.
 * Every read asks the content audience guard, which also reads the account's status. A reader who may not read a
 * review gets the same answer as for a review that does not exist.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class TeamReviewQueryService {
    private final TeamReviewHistoryRepository history;
    private final ReviewRepository reviews;
    private final ReviewSummaryQueryService summaries;
    private final ContentAudienceGuard guard;

    /** One page of the team's history: every review of the team, for a reader whom the guard admits to the team. */
    @Transactional(readOnly = true)
    public CursorPageDTO<ReviewSummaryDTO> history(
            long workspaceId, UUID teamId, long accountId, @Nullable String cursor, int size) {
        if (!guard.mayReadTeam(workspaceId, teamId, accountId))
            throw new EntityNotFoundException("Team project", teamId.toString());
        var position = HistoryCursor.decode(cursor);
        var rows = position == null
                ? history.findFirst(workspaceId, teamId, size + 1)
                : history.findAfter(
                        workspaceId, teamId, position.bucket(), position.orderedBy(), position.reviewId(), size + 1);
        boolean more = rows.size() > size;
        var shown = more ? rows.subList(0, size) : rows;
        var ids = shown.stream().map(HistoryRow::getReviewId).toList();
        var page = reviews.findByWorkspaceIdAndIdIn(workspaceId, ids).stream()
                .collect(Collectors.toMap(Review::getId, Function.identity()));
        var ordered = ids.stream().map(page::get).filter(Objects::nonNull).toList();
        var dtos = summaries.memberSummaries(workspaceId, ordered);
        return new CursorPageDTO<>(
                ordered.stream()
                        .map(review -> Objects.requireNonNull(dtos.get(review.getId())))
                        .toList(),
                more ? HistoryCursor.of(shown.getLast()).encode() : null);
    }

    /**
     * The newest team review of each version that the team's reviews read, for a reader whom the guard admits to the
     * team; empty for every other reader.
     */
    @Transactional(readOnly = true)
    public List<VersionReview> newestOfEachVersion(long workspaceId, UUID teamId, long accountId) {
        if (!guard.mayReadTeam(workspaceId, teamId, accountId)) return List.of();
        return history.findNewestOfEachVersion(workspaceId, teamId).stream()
                .map(row -> new VersionReview(row.getReviewId(), row.getItemVersion(), row.getRequestedAt()))
                .toList();
    }

    /** @param itemVersion the version that the review read, as the review names it */
    public record VersionReview(UUID reviewId, String itemVersion, Instant requestedAt) {}

    @Transactional(readOnly = true)
    public ReviewDetailDTO detail(long workspaceId, UUID reviewId, long accountId) {
        return summaries.memberDetail(workspaceId, readable(workspaceId, reviewId, accountId));
    }

    /** The team review, if the reader may read its own content; otherwise, as an unknown review. */
    public Review readable(long workspaceId, UUID reviewId, long accountId) {
        return findReadable(workspaceId, reviewId, accountId)
                .orElseThrow(() -> new EntityNotFoundException("Review", reviewId.toString()));
    }

    /** The team review, if the reader may read its own content; empty for every other review, as for an unknown one. */
    public Optional<Review> findReadable(long workspaceId, UUID reviewId, long accountId) {
        if (!guard.mayReadReview(workspaceId, reviewId, accountId)) return Optional.empty();
        return Optional.of(summaries.require(workspaceId, reviewId));
    }

    /** A position in the history; clients hand it back and never read it. */
    record HistoryCursor(int bucket, Instant orderedBy, UUID reviewId) {
        private static final Instant LATEST = Instant.parse("9999-12-31T23:59:59Z");

        static HistoryCursor of(HistoryRow row) {
            return new HistoryCursor(row.getBucket(), row.getOrderedBy(), row.getReviewId());
        }

        String encode() {
            return Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString((bucket + "|" + orderedBy + "|" + reviewId).getBytes(StandardCharsets.UTF_8));
        }

        static @Nullable HistoryCursor decode(@Nullable String cursor) {
            if (cursor == null) return null;
            try {
                var parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|", 3);
                if (parts.length != 3) throw invalid(null);
                int bucket = Integer.parseInt(parts[0]);
                if (bucket != TeamReviewHistoryRepository.OPEN && bucket != TeamReviewHistoryRepository.CEILED)
                    throw invalid(null);
                var orderedBy = Instant.parse(parts[1]);
                // A time that PostgreSQL cannot hold is no position in the history.
                if (orderedBy.isBefore(Instant.EPOCH) || orderedBy.isAfter(LATEST)) throw invalid(null);
                return new HistoryCursor(bucket, orderedBy, UUID.fromString(parts[2]));
            } catch (IllegalArgumentException | DateTimeException e) {
                throw invalid(e);
            }
        }

        private static ResponseStatusException invalid(@Nullable Throwable cause) {
            return new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "The cursor is not valid. Reload the list and try again.", cause);
        }
    }
}
