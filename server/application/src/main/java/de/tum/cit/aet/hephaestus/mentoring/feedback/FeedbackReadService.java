package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentoring.feedback.dto.FeedbackCheckDTO;
import de.tum.cit.aet.hephaestus.mentoring.feedback.dto.FeedbackCheckFactsDTO;
import de.tum.cit.aet.hephaestus.mentoring.feedback.dto.FeedbackCopyDTO;
import de.tum.cit.aet.hephaestus.mentoring.feedback.dto.ReviewFeedbackDTO;
import de.tum.cit.aet.hephaestus.mentoring.feedback.dto.ReviewFeedbackDetailDTO;
import de.tum.cit.aet.hephaestus.mentoring.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.mentoring.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.mentoring.feedback.response.FeedbackResponses;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.check.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReasonCountDTO;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FeedbackReadService {
    private final FeedbackRepository feedback;
    private final FeedbackBasisRead basisRead;
    private final FeedbackReviews reviews;
    private final FeedbackListReadQuery listRead;
    private final FeedbackResponseRepository responses;

    public Page<ReviewFeedbackDTO> list(
            long workspaceId, FeedbackQueryFilter filter, Pageable pageable, QuoteAccess access) {
        return listRead.list(workspaceId, filter, pageable, access);
    }

    public long count(long workspaceId, FeedbackQueryFilter filter) {
        return listRead.count(workspaceId, filter);
    }

    public List<ReasonCountDTO> locations(long workspaceId, FeedbackQueryFilter filter) {
        return counts(workspaceId, filter, true);
    }

    public List<ReasonCountDTO> reasons(long workspaceId, FeedbackQueryFilter filter) {
        return counts(workspaceId, filter, false);
    }

    private List<ReasonCountDTO> counts(long workspaceId, FeedbackQueryFilter filter, boolean byLocation) {
        return listRead.counts(workspaceId, filter, byLocation).stream()
                .map(row -> new ReasonCountDTO(row.getReason(), description(row.getReason()), row.getCount()))
                .toList();
    }

    private static String description(String value) {
        String words = value.toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }

    public ReviewFeedbackDetailDTO detail(long workspaceId, UUID id, QuoteAccess access) {
        var detail = listRead.detail(workspaceId, id, access);
        var summary = detail.summary();
        var snapshot = detail.snapshot();
        var row = snapshot.message();
        var copy = new FeedbackCopyDTO(
                DeliveredFeedback.copyId(workspaceId, row.itemId(), row.receipt()),
                FeedbackCopyKind.SUMMARY, 0, snapshot.body(), null, null, null, null,
                row.withdrawn() ? FeedbackCopyState.RETRACTED : FeedbackCopyState.POSTED,
                null, null, null, row.deliveredAt(), null, null, summary.textHidden() ? FeedbackCopyReadback.UNKNOWN : null);
        var response = snapshot.permitted() ? responses.findCurrent(workspaceId, id)
                .filter(FeedbackResponse::isAdminsMayRead).map(FeedbackResponses::dto).orElse(null) : null;
        return new ReviewFeedbackDetailDTO(
                summary.id(), summary.reviewId(), summary.item(), summary.person(), summary.destination(),
                summary.state(), summary.stopReason(), summary.location(), summary.replacesId(),
                summary.createdAt(), summary.deliveredAt(), summary.bodyPreview(), summary.bodyTruncated(),
                summary.textHidden(), summary.checkCount(), summary.copyCounts(), summary.withdrawn(), null,
                snapshot.body(), response, List.of(basisRead.bound(workspaceId, snapshot)), List.of(copy),
                List.of(), List.of(), List.of());
    }

    public List<FeedbackCheckDTO> reviewChecks(long workspaceId, UUID reviewId, long readerAccountId) {
        var readable = reviews.requireReadable(workspaceId, reviewId, readerAccountId);
        var rows = feedback.findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(workspaceId, readable);
        // Private feedback of this review is not shown.
        var shown = rows.isEmpty()
                ? Set.<UUID>of()
                : Set.copyOf(feedback.findReadableIds(
                        workspaceId, rows.stream().map(Feedback::getId).toList()));
        return rows.stream()
                .filter(row -> shown.contains(row.getId()))
                .flatMap(row -> checks(row).stream())
                .toList();
    }

    /**
     * The checks as staff read them. Only some of the reasons that staff read as one come from a check, so a check that
     * failed for one of them, or the checks of feedback that such a reason stopped, would tell those reasons apart.
     */
    private static List<FeedbackCheckDTO> checks(Feedback row) {
        if (StaffStopReasons.folded(row.getStopReason())) return List.of();
        return row.getChecks().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .flatMap(entry -> entry.getValue().checks().stream())
                .filter(check -> !StaffStopReasons.folded(check.reason()))
                .map(check -> new FeedbackCheckDTO(
                        check.stage(),
                        check.allowed(),
                        check.reason(),
                        check.checkedAt(),
                        FeedbackCheckFactsDTO.from(check.facts())))
                .toList();
    }

    /** Staff write only on feedback that a shared page shows. */
    public void requireShown(long workspaceId, UUID id) {
        readable(workspaceId, id);
    }

    private Feedback readable(long workspaceId, UUID id) {
        return feedback.findReadable(id, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Feedback", id.toString()));
    }

}
