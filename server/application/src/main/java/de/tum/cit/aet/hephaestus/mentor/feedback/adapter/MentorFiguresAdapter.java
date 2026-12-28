package de.tum.cit.aet.hephaestus.mentor.feedback.adapter;

import de.tum.cit.aet.hephaestus.mentor.contract.MentorFigures;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Counts delivered feedback, and reads the feedback of a research export with its basis, decisions and responses. Only
 * the person sees their disagreement, its existence included, so a disagreement leaves as no resolution.
 *
 * <p>A window with more feedback than the limit is refused before a row is read.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentorFiguresAdapter implements MentorFigures {
    private final ResearchFeedbackRepository rows;
    private final DeliveredFeedbackRepository counts;

    @Override
    public List<Delivered> delivered(LocalDate from, LocalDate through) {
        return counts.count(from.atStartOfDay(), through.atStartOfDay());
    }

    @Override
    public Optional<ForResearch> forResearch(
            long workspaceId, Set<Long> accounts, Instant from, Instant to, int limit) {
        var ids = rows.idsInWindow(workspaceId, accounts.toArray(Long[]::new), from, to, limit + 1L);
        return ids.size() > limit ? Optional.empty() : Optional.of(rows(workspaceId, ids.toArray(UUID[]::new)));
    }

    private ForResearch rows(long workspaceId, UUID[] ids) {
        return new ForResearch(
                rows.feedback(workspaceId, ids).stream()
                        .map(row -> new FeedbackRow(
                                row.getId(),
                                row.getReviewId(),
                                row.getItemId(),
                                row.getDeveloperId(),
                                row.getDestination(),
                                row.getState(),
                                stopReason(row.getStopReason()),
                                row.getCreatedAt(),
                                row.getDeliveredAt(),
                                row.getReplacesId()))
                        .toList(),
                rows.basis(workspaceId, ids).stream()
                        .map(row -> new BasisRow(
                                row.getFeedbackId(), row.getResultId(), row.getProblemId(), row.getOrdinal()))
                        .toList(),
                rows.decisions(workspaceId, ids).stream()
                        .map(row -> new DecisionRow(row.getFeedbackId(), row.getAction(), row.getDecidedAt()))
                        .toList(),
                rows.responses(workspaceId, ids).stream()
                        .map(row -> new ResponseRow(
                                row.getFeedbackId(),
                                FeedbackResolution.DISAGREE.name().equals(row.getResolution())
                                        ? null
                                        : row.getResolution(),
                                row.getUsefulness(),
                                row.getCreatedAt()))
                        .toList());
    }

    /** A reason that this server does not know may say what the person answered, so it leaves as none. */
    private static @Nullable String stopReason(@Nullable String stored) {
        return Arrays.stream(FeedbackStopReason.values())
                .filter(reason -> reason.name().equals(stored))
                .findFirst()
                .map(reason -> reason.withoutPrivateCause().name())
                .orElse(null);
    }
}
