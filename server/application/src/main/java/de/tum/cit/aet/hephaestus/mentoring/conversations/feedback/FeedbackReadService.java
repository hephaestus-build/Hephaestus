package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.CommentLinks;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackDestinationCountDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.ReviewFeedbackDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.ReviewFeedbackDetailDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.PageReadSnapshot;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.disputes.contract.FindingDisputes;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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
    private final FindingDisputes disputes;
    private final CommentLinks links;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = PageReadSnapshot.TIMEOUT_SECONDS)
    public Page<ReviewFeedbackDTO> list(long workspaceId, FeedbackQueryFilter filter, Pageable pageable) {
        return listRead.list(workspaceId, filter, pageable);
    }

    public long count(long workspaceId, FeedbackQueryFilter filter) {
        return listRead.count(workspaceId, filter);
    }

    public List<FeedbackDestinationCountDTO> destinations(long workspaceId, FeedbackQueryFilter filter) {
        return listRead.destinations(workspaceId, filter);
    }

    public ReviewFeedbackDetailDTO detail(long workspaceId, UUID id, QuoteAccess access) {
        var detail = listRead.detail(workspaceId, id, access);
        var summary = detail.summary();
        var snapshot = detail.snapshot();
        var row = snapshot.message();
        var item = summary.item();
        boolean textHidden = snapshot.body() == null && !row.withdrawn();
        return new ReviewFeedbackDetailDTO(
                summary.id(),
                summary.reviewId(),
                summary.item(),
                summary.person(),
                summary.deliveredAt(),
                summary.withdrawn(),
                snapshot.body(),
                textHidden,
                item == null || row.withdrawn() ? null : links.link(item.reference(), row.receipt()),
                row.receipt(),
                textHidden ? null : response(workspaceId, id, row.person()),
                basisRead.finding(workspaceId, snapshot, access));
    }

    /** What the admins may read of the answer. A disagreement is a Dispute, which each reader of the review reads. */
    private @Nullable FeedbackResponseDTO response(long workspaceId, UUID id, @Nullable Long person) {
        var answer = responses
                .findCurrent(workspaceId, id)
                .filter(current -> current.adminsMayRead() && !current.cleared())
                .orElse(null);
        var said = person == null
                ? null
                : disputes.of(workspaceId, person, List.of(id)).get(id);
        return answer == null && said == null ? null : FeedbackResponseService.response(answer, said);
    }
}
