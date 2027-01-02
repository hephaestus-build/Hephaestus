package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackCopyDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.ReviewFeedbackDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.ReviewFeedbackDetailDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponses;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.PageReadSnapshot;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.reviewoutput.dto.ReasonCountDTO;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FeedbackReadService {
    private final FeedbackBasisRead basisRead;
    private final FeedbackListReadQuery listRead;
    private final FeedbackResponseRepository responses;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = PageReadSnapshot.TIMEOUT_SECONDS)
    public Page<ReviewFeedbackDTO> list(long workspaceId, FeedbackQueryFilter filter, Pageable pageable) {
        return listRead.list(workspaceId, filter, pageable);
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
                FeedbackCopyKind.SUMMARY,
                0,
                snapshot.body(),
                null,
                null,
                null,
                null,
                row.withdrawn() ? FeedbackCopyState.RETRACTED : FeedbackCopyState.POSTED,
                null,
                null,
                null,
                row.deliveredAt(),
                null,
                null,
                summary.textHidden() ? FeedbackCopyReadback.UNKNOWN : null);
        var response = snapshot.permitted()
                ? responses
                        .findCurrent(workspaceId, id)
                        .filter(FeedbackResponse::isAdminsMayRead)
                        .map(FeedbackResponses::dto)
                        .orElse(null)
                : null;
        return new ReviewFeedbackDetailDTO(
                summary.id(),
                summary.reviewId(),
                summary.item(),
                summary.person(),
                summary.destination(),
                summary.state(),
                summary.stopReason(),
                summary.location(),
                summary.replacesId(),
                summary.createdAt(),
                summary.deliveredAt(),
                summary.bodyPreview(),
                summary.bodyTruncated(),
                summary.textHidden(),
                summary.checkCount(),
                summary.copyCounts(),
                summary.withdrawn(),
                null,
                snapshot.body(),
                response,
                List.of(basisRead.bound(workspaceId, snapshot)),
                List.of(copy),
                List.of(),
                List.of(),
                List.of());
    }
}
