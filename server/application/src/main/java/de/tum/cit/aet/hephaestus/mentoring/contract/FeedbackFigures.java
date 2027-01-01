package de.tum.cit.aet.hephaestus.mentoring.contract;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** What Hephaestus tells about its feedback without its text, for research. */
public interface FeedbackFigures {
    /**
     * The feedback for these accounts in one workspace, created in {@code [from, to)}, with its basis, decisions and
     * responses. The caller names only people whose research consent it has checked. No feedback of a board review or a
     * board review is in it. The caller still leaves out feedback whose basis it does not export. Empty
     * when more than {@code limit} feedback matches. It runs in the caller's transaction, so it reads the same state as
     * the caller.
     */
    Optional<ForResearch> forResearch(long workspaceId, Set<Long> accounts, Instant from, Instant to, int limit);

    record ForResearch(
            List<FeedbackRow> feedback,
            List<BasisRow> basis,
            List<DecisionRow> decisions,
            List<ResponseRow> responses) {}

    /** {@code stopReason} is the reason without a private cause, and null when this server does not know it. */
    record FeedbackRow(
            UUID id,
            UUID reviewId,
            @Nullable Long itemId,
            long developerId,
            String destination,
            String state,
            @Nullable String stopReason,
            Instant createdAt,
            @Nullable Instant deliveredAt,
            @Nullable UUID replacesId) {}

    record BasisRow(
            UUID feedbackId, UUID checkId, @Nullable UUID problemId, int ordinal) {}

    record DecisionRow(UUID feedbackId, String action, Instant decidedAt) {}

    /** A disagreement carries no resolution: only the person sees it, and its existence too. */
    record ResponseRow(
            UUID feedbackId,
            @Nullable String resolution,
            @Nullable String usefulness,
            Instant createdAt) {}
}
