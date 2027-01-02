package de.tum.cit.aet.hephaestus.reviews.triggers.handler;

import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;

public final class RetainedFeedbackTestData {
    private RetainedFeedbackTestData() {}

    public static Feedback onWork(
            JdbcTemplate jdbc, FeedbackRepository feedback, ItemRef item, long developerId, FeedbackState state) {
        UUID reviewId = UUID.randomUUID();
        Instant at = Instant.now();
        jdbc.update(
                "INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,ordered_at,status,completed_at,version_kind,"
                        + "audience) VALUES (?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),'ITEM','retained:one','BACKFILL',?,'COMPLETE',?,'ITEM_REVISION','PERSONAL')",
                reviewId,
                item.workspaceId(),
                item.itemId(),
                item.itemId(),
                item.workspaceId(),
                Timestamp.from(at),
                Timestamp.from(at));
        return feedback.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(item.workspaceId())
                .reviewId(reviewId)
                .itemId(item.itemId())
                .itemKind(item.kind().value())
                .developerId(developerId)
                .destination(FeedbackDestination.ON_WORK)
                .state(state)
                .body("Retained feedback")
                .createdAt(at)
                .deliveredAt(at)
                .build());
    }

    public static FeedbackCopy posted(
            Feedback feedback, FeedbackCopyKind kind, int position, @Nullable String ref, @Nullable String url) {
        boolean anchored = kind == FeedbackCopyKind.LINE_NOTE || kind == FeedbackCopyKind.FILE_NOTE;
        Instant at = Instant.now();
        return FeedbackCopy.builder()
                .id(UUID.randomUUID())
                .workspaceId(feedback.getWorkspaceId())
                .feedbackId(feedback.getId())
                .kind(kind)
                .position(position)
                .state(FeedbackCopyState.POSTED)
                .externalRef(ref)
                .externalUrl(url)
                .createdAt(at)
                .postedAt(at)
                .body(anchored ? "Retained note" : null)
                .path(anchored ? "src/A.java" : null)
                .startLine(anchored ? 4 : null)
                .endLine(anchored ? 4 : null)
                .side(anchored ? CitationSide.NEW : null)
                .build();
    }
}
