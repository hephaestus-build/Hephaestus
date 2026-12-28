package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.TimeUuidCursor;
import de.tum.cit.aet.hephaestus.reviews.review.dto.MyReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@ConditionalOnServerRole
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MyReviewsQueryService {
    private final ReviewItemRepository items;
    private final CurrentDeveloperLookup developer;
    private final ReviewLiveQueryService live;
    private final ProductReferenceQuery references;
    private final StandingWorkspaceAccess access;

    public CursorPageDTO<MyReviewDTO> list(long workspaceId, @Nullable String cursor, int size) {
        if (size < 1 || size > 100) throw new IllegalArgumentException("Invalid review page size");
        var before = TimeUuidCursor.decode(cursor);
        long account = developer.currentDeveloperIdElseThrow();
        if (!access.isMember(workspaceId, account))
            throw new EntityNotFoundException("Workspace", Long.toString(workspaceId));
        var enabled = live.enabled(workspaceId, items.practicesNamingPerson(workspaceId, account));
        var authored = live.workHistory(workspaceId, account, null).stream()
                .map(row -> row.getReviewId())
                .distinct()
                .toArray(UUID[]::new);
        if (enabled.isEmpty() && authored.length == 0) return CursorPageDTO.empty();
        var rows = items.ownItems(
                workspaceId,
                account,
                enabled.toArray(Long[]::new),
                authored,
                before == null ? Instant.parse("9999-12-31T23:59:59Z") : before.at(),
                before == null ? new UUID(-1, -1) : before.id(),
                size + 1);
        var page = rows.stream().limit(size).toList();
        var labels = references.modelItems(
                workspaceId,
                page.stream().map(ReviewItemRepository.OwnItem::getItemId).toList());
        var content = page.stream()
                .map(row -> {
                    var item = labels.get(row.getItemId());
                    String label = item == null ? "Unavailable work" : item.label();
                    return new MyReviewDTO(
                            row.getReviewId(),
                            Long.toString(row.getItemId()),
                            item != null && item.container() != null
                                    ? item.container() + " " + label
                                    : label + " · " + row.getItemId(),
                            ReviewStatus.valueOf(row.getStatus()),
                            row.getCreatedAt());
                })
                .toList();
        return new CursorPageDTO<>(
                content,
                rows.size() > size
                        ? new TimeUuidCursor(
                                        page.getLast().getCreatedAt(),
                                        page.getLast().getReviewId())
                                .encode()
                        : null);
    }
}
