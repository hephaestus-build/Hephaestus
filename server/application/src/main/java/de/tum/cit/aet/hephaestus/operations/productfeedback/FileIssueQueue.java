package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.ai.usage.productfeedback.drafting.ProductFeedbackDrafts;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionRequest;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionRevisions;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionState;
import de.tum.cit.aet.hephaestus.context.commands.action.IssueActions;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreScope;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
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

    /** The ends after which GitHub may not have what the action wanted. */
    private static final Set<ActionState> NOT_DONE =
            Set.of(ActionState.FAILED, ActionState.CANCELLED, ActionState.UNCERTAIN);

    private static final Set<ActionState> ANY_END =
            Set.of(ActionState.DONE, ActionState.FAILED, ActionState.CANCELLED, ActionState.UNCERTAIN);

    private final ActionRevisions actions;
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
     * Queues the draft of a report that just entered {@link FilingState#DRAFT_QUEUED}, as one run of the runtime. A report
     * whose author was not told about the model, or that no model or daily limit lets draft, goes to routing without a
     * draft instead.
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
        queue.enqueue(new ProductFeedbackDrafts.Subject(filing.getFeedbackId(), filing.getAttempt()));
    }

    private boolean overBudget(ProductFeedback report, ProductFeedbackDestination destination, Instant now) {
        Instant day = now.truncatedTo(ChronoUnit.DAYS);
        return filings.countDraftedSince(day) >= destination.getDailyDraftLimit()
                || filings.countDraftedByAccountSince(Objects.requireNonNull(report.getAccountId()), day)
                        >= ACCOUNT_DAILY_DRAFTS;
    }

    /** Queues the filing of a report's first issue, in the transaction that hands the report over. */
    void enqueue(FileIssueAdapter.File file, @Nullable Long accountId, Instant reportCreatedAt) {
        enqueue(IssueActionKeys.key(file.feedbackId()), file, accountId, reportCreatedAt, NOT_DONE);
    }

    /**
     * Queues the publication of a private issue, after the report's other writes.
     *
     * @return false when this publication already waits, runs or is done
     */
    boolean publish(
            UUID feedbackId,
            String privateNode,
            Instant requestedAt,
            @Nullable Long accountId,
            Instant reportCreatedAt) {
        return enqueue(
                        IssueActionKeys.key(IssueRenderer.promotionMarker(feedbackId, privateNode)),
                        new FileIssueAdapter.Publish(feedbackId, requestedAt),
                        accountId,
                        reportCreatedAt,
                        NOT_DONE)
                .isPresent();
    }

    /**
     * Queues the move of the issue that this key names.
     *
     * @return the action, or empty while another write of the issue waits or runs
     */
    Optional<UUID> move(String key, FileIssueAdapter.Move move, @Nullable Long accountId, Instant reportCreatedAt) {
        return enqueue(key, move, accountId, reportCreatedAt, ANY_END);
    }

    private Optional<UUID> enqueue(
            String key,
            FileIssueAdapter.Wish wish,
            @Nullable Long accountId,
            Instant reportCreatedAt,
            Set<ActionState> ended) {
        return actions.enqueueAgain(
                ActionRequest.keyedByIdempotency(
                        IssueActions.KIND,
                        null,
                        IssueActionKeys.lane(wish.feedbackId()),
                        key,
                        FileIssueAdapter.payload(mapper, wish),
                        new ActionRequest.Options(
                                accountId,
                                FilingService.MAX_ATTEMPTS,
                                null,
                                null,
                                new RestoreScope.SourceTime(reportCreatedAt))),
                Duration.ZERO,
                ended);
    }
}
