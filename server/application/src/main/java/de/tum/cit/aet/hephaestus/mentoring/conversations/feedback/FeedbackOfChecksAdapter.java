package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackOfChecks;
import de.tum.cit.aet.hephaestus.reviews.review.dto.FeedbackAfterReviewDTO;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class FeedbackOfChecksAdapter implements FeedbackOfChecks {
    private final OwnerScope owners;
    private final FeedbackQueryRepository queries;
    private final FeedbackBasisRead basis;
    private final ReviewFeedbackRead decisions;

    @Override
    public Map<UUID, FeedbackAfterReviewDTO> afterReviews(long workspaceId, Collection<UUID> reviewIds, boolean own) {
        return decisions.read(workspaceId, reviewIds, own);
    }

    @Override
    public List<Piece> forStaff(long workspaceId, Collection<UUID> checkIds, QuoteAccess access) {
        if (checkIds.isEmpty()) return List.of();
        owners.keepWorkspaceJob(workspaceId);
        var messages = queries.ofChecks(workspaceId, checkIds);
        if (messages.isEmpty()) return List.of();
        var snapshots = basis.readAll(workspaceId, messages, access);
        var pieces = new ArrayList<Piece>();
        for (var row : messages) {
            var snapshot = Objects.requireNonNull(snapshots.get(row.id()));
            var body = snapshot.body();
            var state = row.withdrawn() ? CopyState.REMOVED : body == null ? CopyState.UNKNOWN : CopyState.POSTED;
            pieces.add(new OnWork(
                    row.id(),
                    List.of(row.checkId()),
                    State.DELIVERED,
                    row.deliveredAt(),
                    body,
                    body == null && !row.withdrawn(),
                    List.of(new Copy(Kind.SUMMARY, state, row.deliveredAt(), null))));
        }
        return List.copyOf(pieces);
    }
}
