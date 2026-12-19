package de.tum.cit.aet.hephaestus.reviews.practices.adapter;

import de.tum.cit.aet.hephaestus.core.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonFeedbackAnswerRedaction;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.practices.advice.AdviceRedaction;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.FeedbackCopyCleanupCustody;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.review.report.ScanReportService;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.AdviceStaleCause;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The one way that an integration's erasure removes the practice results derived from its work, and their feedback:
 * the same rows whether a disconnect, an uninstall or a person's erasure asks (ADR 0024). Callers select the results.
 * The advice written from them loses its text in the same transaction (ADR 0160). Unless the results reach their
 * retention, so do the Hephaestus answers that showed the feedback in a conversation, with what derives from them.
 *
 * <p>It locks the reviews, then the results in id order, then reads and locks their feedback, then the copies, as
 * feedback composition takes them. A composer that cites a selected result shares its key, so its feedback commits
 * before the read or waits until the results are gone. Unless the results reach their retention, the caller already
 * holds the workspace's context fence: a caller that takes it too late is refused here.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class DerivedResultEraser {
    private final PracticesPrivacyRepository rows;
    private final FeedbackCopyCleanupCustody custody;
    private final ScanReportService reports;
    private final ResultRepository results;
    private final ConversationContextLocks context;
    private final AdviceRedaction advice;
    private final PersonFeedbackAnswerRedaction answers;

    /**
     * Erases {@code ids} and the feedback based on them in the caller's transaction; returns the rows erased. The cause
     * tells the conversation side whether the answers that read advice from them go too.
     */
    int erase(long ws, List<UUID> ids, AdviceStaleCause cause) {
        if (cause != AdviceStaleCause.RETENTION) context.requireExcluded(ws);
        if (ids.isEmpty()) return 0;
        var selected = ids.toArray(UUID[]::new);
        reports.eraseResultReferences(ws, ids);
        results.lockInIdOrder(ws, selected);
        var feedback = rows.feedbackForResults(ws, selected);
        custody.requireAcknowledged(ws, feedback);
        advice.beforeResultsDeleted(ws, ids, cause);
        if (cause != AdviceStaleCause.RETENTION && !feedback.isEmpty()) redactChatAnswers(ws, feedback);
        int erased = rows.deleteFeedbackForResults(ws, selected);
        return erased + rows.deleteResults(ws, selected);
    }

    /** After the results and the advice are locked, as the person erasure orders them, and before the copies go. */
    private void redactChatAnswers(long ws, List<UUID> feedback) {
        var turns = new LinkedHashSet<UUID>();
        var entries = new LinkedHashSet<UUID>();
        for (var copy : rows.chatCopiesOf(ws, feedback.toArray(UUID[]::new))) {
            UUID turn = copy.getTurn();
            UUID entry = copy.getEntry();
            if (turn != null) turns.add(turn);
            if (entry != null) entries.add(entry);
        }
        if (!turns.isEmpty() || !entries.isEmpty())
            answers.redact(answers.claimedAnswers(Map.of(ws, turns), entries, null));
    }
}
