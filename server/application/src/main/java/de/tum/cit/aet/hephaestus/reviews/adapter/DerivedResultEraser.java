package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanReportService;
import de.tum.cit.aet.hephaestus.reviews.spi.AdviceStaleCause;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackErasure;
import java.util.List;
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
 * before the read or waits until the results are gone. The mentor holds the feedback side ({@link FeedbackErasure}).
 * Unless the results reach their retention, the caller already holds the workspace's context fence: a caller that
 * takes it too late is refused here.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class DerivedResultEraser {
    private final PracticesPrivacyRepository rows;
    private final FeedbackErasure erasure;
    private final ScanReportService reports;
    private final ResultRepository results;
    private final ConversationContextLocks context;

    /**
     * Erases {@code ids} and the feedback based on them, each with its whole quiet-edit lineage, in the caller's
     * transaction; returns the rows erased. The cause tells the conversation side whether the answers that read advice
     * from them go too.
     */
    int erase(long ws, List<UUID> ids, AdviceStaleCause cause) {
        if (cause != AdviceStaleCause.RETENTION) context.requireExcluded(ws);
        if (ids.isEmpty()) return 0;
        var selected = ids.toArray(UUID[]::new);
        reports.eraseResultReferences(ws, ids);
        results.lockInIdOrder(ws, selected);
        int erased = erasure.eraseBasedOn(ws, ids, cause);
        return erased + rows.deleteResults(ws, selected);
    }
}
