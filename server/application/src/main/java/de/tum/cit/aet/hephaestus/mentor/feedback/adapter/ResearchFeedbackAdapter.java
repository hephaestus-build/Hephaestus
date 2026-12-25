package de.tum.cit.aet.hephaestus.mentor.feedback.adapter;

import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchDatasetSource;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.BasisRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.DecisionRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.FeedbackRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.ResponseRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchWindow;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * The feedback of the research export, with its basis, decisions and responses. Only the person sees their
 * disagreement, its existence included, so a disagreement leaves as no resolution. A stop reason leaves as the export
 * names it.
 *
 * <p>The feedback of the window is read in pages of keys, and each page passes the audience rule of
 * {@code FeedbackRepository#findShownIds} before it counts. So no more than one page of candidates and the feedback that
 * the rule admits are in memory, and the window is refused at the first row over the limit. Candidates that the
 * audience rule drops, such as a team review's feedback, never count (ADR 0167 decision 3).
 */
@Component
@ConditionalOnServerRole
class ResearchFeedbackAdapter implements ResearchDatasetSource {
    /** Keys per page: one statement of the audience rule binds that many ids. */
    static final int PAGE = 10_000;

    private final ResearchFeedbackRepository rows;
    private final FeedbackRepository feedback;
    private final int page;
    private final int limit;

    @Autowired
    ResearchFeedbackAdapter(ResearchFeedbackRepository rows, FeedbackRepository feedback) {
        this(rows, feedback, PAGE, ResearchWindow.Limit.FEEDBACK.rows());
    }

    ResearchFeedbackAdapter(ResearchFeedbackRepository rows, FeedbackRepository feedback, int page, int limit) {
        this.rows = rows;
        this.feedback = feedback;
        this.page = page;
        this.limit = limit;
    }

    @Override
    public Phase phase() {
        return Phase.FEEDBACK;
    }

    @Override
    public ResearchRows read(ResearchWindow window, ResearchRows earlier) {
        long workspaceId = window.workspaceId();
        UUID[] ids = shown(window).toArray(UUID[]::new);
        return earlier.withFeedback(rows.feedback(workspaceId, ids).stream()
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
                        .toList())
                .withBasis(rows.basis(workspaceId, ids).stream()
                        .map(row -> new BasisRow(
                                row.getFeedbackId(), row.getResultId(), row.getProblemId(), row.getOrdinal()))
                        .toList())
                .withDecisions(rows.decisions(workspaceId, ids).stream()
                        .map(row -> new DecisionRow(row.getFeedbackId(), row.getAction(), row.getDecidedAt()))
                        .toList())
                .withResponses(rows.responses(workspaceId, ids).stream()
                        .map(row -> new ResponseRow(
                                row.getFeedbackId(),
                                FeedbackResolution.DISAGREE.name().equals(row.getResolution())
                                        ? null
                                        : row.getResolution(),
                                row.getUsefulness(),
                                row.getCreatedAt()))
                        .toList());
    }

    /** The feedback of the window that the audience rule admits, refused at the first one over the limit. */
    private List<UUID> shown(ResearchWindow window) {
        var shown = new ArrayList<UUID>();
        @Nullable UUID after = null;
        List<UUID> candidates;
        do {
            candidates = after == null
                    ? rows.firstCandidates(window.workspaceId(), window.accountIds(), window.from(), window.to(), page)
                    : rows.candidatesAfter(
                            window.workspaceId(), window.accountIds(), window.from(), window.to(), after, page);
            if (candidates.isEmpty()) {
                break;
            }
            shown.addAll(feedback.findShownIds(window.workspaceId(), candidates));
            if (shown.size() > limit) {
                throw ResearchWindow.tooMany();
            }
            after = candidates.get(candidates.size() - 1);
        } while (candidates.size() == page);
        return shown;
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
