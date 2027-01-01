package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.context.commands.spi.InlineCommentWriter;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class EarlierCommentReadback {
    private final FeedbackRepository feedback;
    private final FeedbackCopyRepository copies;
    private final FeedbackTargetResolver targets;
    private final List<InlineCommentWriter> readers;
    private final FeedbackSendTransactions transactions;

    void read(FeedbackSendTransactions.Attempt attempt, ActionAttempt owner) {
        var row = attempt.feedback();
        var target = targets.resolve(row);
        var matching = readers.stream()
                .filter(reader -> reader.kind().equals(target.integration().kind()))
                .toList();
        if (matching.size() != 1) return;
        String earlierId = row.getComposition().path("editOf").asString(null);
        var prior = earlierId == null
                ? null
                : feedback.findByIdAndWorkspaceId(UUID.fromString(earlierId), row.getWorkspaceId())
                        .orElse(null);
        if (prior != null
                && (row.getDeveloperId() != prior.getDeveloperId()
                        || !Objects.equals(row.getItemId(), prior.getItemId())
                        || prior.getComposition().path("humanControlled").asBoolean(false))) return;
        var earlier = prior == null
                ? List.<FeedbackCopy>of()
                : copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(row.getWorkspaceId(), prior.getId());
        var receipts = new ArrayList<CopyReceipt>();
        for (var copy : attempt.copies()) {
            String marker = copy.getWriteMarker();
            if (copy.getState() != FeedbackCopyState.WRITE_STARTED || marker == null) continue;
            var place = place(copy, earlier);
            if (place == null) continue;
            var address = new CopyReceipt(
                    copy.getId(),
                    CopyDisposition.PRESERVED_EXISTING,
                    place.ref(),
                    place.url(),
                    true,
                    null,
                    place.copy().getThreadRef());
            var confirmed = matching.getFirst().confirmEarlierComment(target, address, marker);
            if (confirmed != null) receipts.add(confirmed);
        }
        if (!receipts.isEmpty()) transactions.receipt(row.getWorkspaceId(), row.getId(), owner, receipts);
    }

    private static @Nullable Place place(FeedbackCopy copy, List<FeedbackCopy> earlier) {
        String stored = copy.getEditedRef();
        for (var prior : earlier) {
            if (prior.getKind() != copy.getKind() || prior.getPosition() != copy.getPosition()) continue;
            String ref = prior.getExternalRef();
            if (ref != null)
                return stored == null || stored.equals(ref) ? new Place(prior, ref, prior.getExternalUrl()) : null;
        }
        return stored == null ? null : new Place(copy, stored, copy.getEditedUrl());
    }

    private record Place(
            FeedbackCopy copy, String ref, @Nullable String url) {}
}
