package de.tum.cit.aet.hephaestus.mentor.feedback.adapter;

import de.tum.cit.aet.hephaestus.mentor.contract.MentorFigures;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Counts delivered feedback, and reads the feedback of a research export with its basis, decisions and responses. Only
 * the person sees their disagreement, its existence included, so a disagreement leaves as no resolution.
 *
 * <p>The feedback of the window is read in pages of keys, and each page passes the audience rule of
 * {@code FeedbackRepository#findShownIds} before it counts. So no more than one page of candidates and the feedback that
 * the rule admits are in memory, and the window is refused at the first row over the limit. Candidates that the
 * audience rule drops, such as a team review's feedback, never count (ADR 0167 decision 3).
 */
@Component
@ConditionalOnServerRole
class MentorFiguresAdapter implements MentorFigures {
    /** Keys per page: one statement of the audience rule binds that many ids. */
    static final int PAGE = 10_000;

    private final ResearchFeedbackRepository rows;
    private final FeedbackRepository feedback;
    private final DeliveredFeedbackRepository counts;
    private final int page;

    @Autowired
    MentorFiguresAdapter(
            ResearchFeedbackRepository rows, FeedbackRepository feedback, DeliveredFeedbackRepository counts) {
        this(rows, feedback, counts, PAGE);
    }

    MentorFiguresAdapter(
            ResearchFeedbackRepository rows,
            FeedbackRepository feedback,
            DeliveredFeedbackRepository counts,
            int page) {
        this.rows = rows;
        this.feedback = feedback;
        this.counts = counts;
        this.page = page;
    }

    @Override
    public List<Delivered> delivered(LocalDate from, LocalDate through) {
        return counts.count(from.atStartOfDay(), through.atStartOfDay());
    }

    @Override
    public Optional<ForResearch> forResearch(
            long workspaceId, Set<Long> accounts, Instant from, Instant to, int limit) {
        return shown(workspaceId, accounts.toArray(Long[]::new), from, to, limit)
                .map(shown -> rows(workspaceId, shown.toArray(UUID[]::new)));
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

    /** The feedback of the window that the audience rule admits, and empty at the first one over the limit. */
    private Optional<List<UUID>> shown(long workspaceId, Long[] accounts, Instant from, Instant to, int limit) {
        var shown = new ArrayList<UUID>();
        @Nullable UUID after = null;
        List<UUID> candidates;
        do {
            candidates = after == null
                    ? rows.firstCandidates(workspaceId, accounts, from, to, page)
                    : rows.candidatesAfter(workspaceId, accounts, from, to, after, page);
            if (candidates.isEmpty()) {
                break;
            }
            shown.addAll(feedback.findShownIds(workspaceId, candidates));
            if (shown.size() > limit) {
                return Optional.empty();
            }
            after = candidates.get(candidates.size() - 1);
        } while (candidates.size() == page);
        return Optional.of(shown);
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
