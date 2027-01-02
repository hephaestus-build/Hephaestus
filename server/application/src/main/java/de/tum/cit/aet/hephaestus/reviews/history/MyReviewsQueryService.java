package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.OpenableItems;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.TimeUuidCursor;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.history.dto.MyReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@ConditionalOnServerRole
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class MyReviewsQueryService {
    private final ReviewRepository items;
    private final CurrentDeveloperLookup developer;
    private final ReviewRequestTransactions transactions;
    private final OpenableItems work;
    private final ProductReferenceQuery references;
    private final StandingWorkspaceAccess access;

    public CursorPageDTO<MyReviewDTO> list(long workspaceId, @Nullable String cursor, int size) {
        if (size < 1 || size > 100) throw new IllegalArgumentException("Invalid review page size");
        var before = TimeUuidCursor.decode(cursor);
        long account = developer.currentDeveloperIdElseThrow();
        if (!access.isMember(workspaceId, account))
            throw new EntityNotFoundException("Workspace", Long.toString(workspaceId));
        while (true) {
            var rows = candidates(workspaceId, account, before, size + 1);
            var page = rows.stream().limit(size).toList();
            var content = visible(workspaceId, account, page);
            if (rows.size() <= size) return new CursorPageDTO<>(content, null);
            // A cursor discloses a review id. Only the server may advance past a page that the reader cannot see.
            if (!content.isEmpty()) {
                var last = content.getLast();
                return new CursorPageDTO<>(content, new TimeUuidCursor(last.createdAt(), last.reviewId()).encode());
            }
            before = new TimeUuidCursor(
                    page.getLast().getCreatedAt(), page.getLast().getReviewId());
        }
    }

    private List<ReviewRepository.OwnItem> candidates(
            long workspaceId, long account, @Nullable TimeUuidCursor before, int limit) {
        return transactions.readOfWorkspace(
                workspaceId,
                () -> items.ownItems(
                        workspaceId,
                        account,
                        before == null ? Instant.parse("9999-12-31T23:59:59Z") : before.at(),
                        before == null ? new UUID(-1, -1) : before.id(),
                        limit));
    }

    private List<MyReviewDTO> visible(long workspaceId, long account, List<ReviewRepository.OwnItem> page) {
        if (page.isEmpty()) return List.of();
        var ids = page.stream()
                .map(ReviewRepository.OwnItem::getItemId)
                .distinct()
                .toList();
        var opening = work.open(workspaceId, account, ids);
        var labels = references.items(workspaceId, opening.items());
        var open = opening.recheck();
        return page.stream()
                .filter(row -> row.getRequested()
                        || ReviewStatus.valueOf(row.getStatus()).isTerminal()
                        || open.contains(row.getItemId()))
                .map(row -> {
                    var item = open.contains(row.getItemId()) ? labels.get(row.getItemId()) : null;
                    return new MyReviewDTO(
                            row.getReviewId(),
                            Long.toString(row.getItemId()),
                            item == null ? ProviderReference.UNAVAILABLE : item.reference(),
                            ReviewStatus.valueOf(row.getStatus()),
                            row.getCreatedAt());
                })
                .toList();
    }
}
