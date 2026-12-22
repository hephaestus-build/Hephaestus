package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.aimodels.productfeedback.drafting.ProductFeedbackDrafts;
import de.tum.cit.aet.hephaestus.connections.provider.SilentModeQuery;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Queues a report's draft run and its outbox effects in the caller's transaction. */
@Component
@RequiredArgsConstructor
class FileIssueQueue {
    static final int ACCOUNT_DAILY_DRAFTS = 5;

    private final AgentActions actions;
    private final ObjectMapper mapper;
    private final DestinationSettings destinations;
    private final ProductFeedbackFilingRepository filings;
    private final Optional<ProductFeedbackDrafts.Queue> draftRuns;
    private final SilentModeQuery silentMode;

    /** Whether Silent Mode holds every report that goes to GitHub. A draft run writes nothing there and goes on. */
    boolean heldBySilentMode() {
        return silentMode.isSilentModeEngaged();
    }

    /**
     * Queues the draft of a report that just entered {@link FilingState#DRAFT_QUEUED}, as one sandbox run. A report whose author was not told about the model, or that no model or daily limit lets draft, goes to
     * routing without a draft instead.
     */
    void draft(ProductFeedbackFiling filing, ProductFeedback report, Instant now) {
        var queue = draftRuns.orElse(null);
        ProductFeedbackDestination destination = destinations.current();
        // A report whose author was not told about the model never reaches one, whatever path led here.
        if (queue == null
                || !filing.isFileDisclosed()
                || destination.getLlmModelId() == null
                || filing.getPromptInput() == null
                || overBudget(report, destination, now)) {
            DraftingService.answered(filing, null, now);
            return;
        }
        filing.setAttempt(filing.getAttempt() + 1);
        filing.setDraftingStartedAt(now);
        filing.setUpdatedAt(now);
        queue.enqueue(
                new ProductFeedbackDrafts.Subject(filing.getFeedbackId(), filing.getAttempt()), DraftingService.EXPIRY);
    }

    private boolean overBudget(ProductFeedback report, ProductFeedbackDestination destination, Instant now) {
        Instant day = now.truncatedTo(ChronoUnit.DAYS);
        return filings.countDraftedSince(day) >= destination.getDailyDraftLimit()
                || filings.countDraftedByAccountSince(Objects.requireNonNull(report.getAccountId()), day)
                        >= ACCOUNT_DAILY_DRAFTS;
    }

    void enqueue(FileIssueAdapter.Payload payload, @Nullable Long accountId, Instant reportCreatedAt) {
        actions.enqueue(FileIssueAdapter.request(mapper, payload, accountId, reportCreatedAt));
    }

    /** Queues the scrub of one erased report's issue, due after {@code delay}; it gives up at {@code until}. */
    void cleanup(UUID recordId, Duration delay, Instant until) {
        actions.enqueueNew(CleanupIssueAdapter.request(mapper, recordId, until), delay);
    }

    /** Queues a {@code /publish} command, in the report's lane, after its filing. */
    void publish(UUID feedbackId, Instant requestedAt, @Nullable Long accountId, Instant reportCreatedAt) {
        actions.enqueue(PublishReportAdapter.request(mapper, feedbackId, requestedAt, accountId, reportCreatedAt));
    }
}
