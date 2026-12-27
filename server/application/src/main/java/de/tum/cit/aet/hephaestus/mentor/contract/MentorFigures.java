package de.tum.cit.aet.hephaestus.mentor.contract;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** What the Mentor tells about its feedback without its text: counts over all workspaces, and rows for research. */
public interface MentorFigures {
    /**
     * How much feedback was delivered in each half-year from the one that starts at {@code from} through the one that
     * starts at {@code through}, over all workspaces, from event time in UTC. Feedback of a trial, a team review or a
     * private review does not count. A half-year without delivered feedback has no entry. The counts are not fit to
     * publish: the caller hides small numbers.
     */
    List<Delivered> delivered(LocalDate from, LocalDate through);

    /**
     * The delivered feedback of one half-year. No workspace, person or record is named.
     *
     * @param period the first month of the half-year, such as {@code 2026-04}
     * @param workspaces how many workspaces add to the total
     * @param largest the largest part that one workspace adds
     */
    record Delivered(String period, long workspaces, long total, long largest) {}

    /**
     * The feedback for these accounts in one workspace, created in {@code [from, to)}, with its basis, decisions and
     * responses. The caller names only people whose research consent it has checked. No feedback of a team review or a
     * private review is in it. The caller still leaves out feedback whose basis it does not export. Empty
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
            UUID feedbackId, UUID resultId, @Nullable UUID problemId, int ordinal) {}

    record DecisionRow(UUID feedbackId, String action, Instant decidedAt) {}

    /** A disagreement carries no resolution: only the person sees it, and its existence too. */
    record ResponseRow(
            UUID feedbackId,
            @Nullable String resolution,
            @Nullable String usefulness,
            Instant createdAt) {}
}
