package de.tum.cit.aet.hephaestus.reviews.runtime;

import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.aimodels.runtime.WorkspaceTextErasures;
import de.tum.cit.aet.hephaestus.platform.events.ContentFree;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardTextRun;
import de.tum.cit.aet.hephaestus.work.evidence.StepDetails;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

/** Queue under the review lock. The transport must never hold that lock across a remote call. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
public class RuntimeControls {
    private final ReviewRequestTransactions transactions;
    private final ReviewRepository reviews;
    private final ReviewRunRepository runs;
    private final RuntimeClient client;
    private final StepDetails details;
    private final ApplicationEventPublisher events;

    public record Command(
            long workspaceId,
            UUID reviewId,
            UUID runId,
            @ContentFree String audience,
            long generation,
            boolean erase) {}

    public void request(Review review, boolean erase) {
        for (var run : runs.findByWorkspaceIdAndReviewId(review.getWorkspaceId(), review.getId()))
            publish(review, run, erase);
        if (erase) eraseTexts(review.getWorkspaceId(), review.getId(), review.getAudience());
    }

    /** The text runs of a board review hold its results. */
    private void eraseTexts(long workspaceId, UUID reviewId, ReviewAudience audience) {
        if (audience != ReviewAudience.BOARD) return;
        for (var text : BoardTextRun.of(reviewId))
            events.publishEvent(new WorkspaceTextErasures.Erase(workspaceId, text.id()));
    }

    void stop(Review review, ReviewRun run) {
        publish(review, run, false);
    }

    private void publish(Review review, ReviewRun run, boolean erase) {
        if (run.getJobId() != null) return;
        var binding = RuntimeBinding.of(review, run.getRunId());
        events.publishEvent(new Command(
                binding.workspace(), review.getId(), binding.run(), binding.audience(), binding.generation(), erase));
    }

    /** Resolve routing IDs before the parent's cascade removes the assignments. */
    public void eraseBeforeDeletion(long workspaceId, @Nullable Long trialPractice) {
        var addresses = transactions.readOfWorkspace(workspaceId, () -> runs.addresses(workspaceId, trialPractice));
        for (var address : addresses)
            events.publishEvent(new Command(
                    workspaceId,
                    address.getReviewId(),
                    address.getRunId(),
                    address.getAudience().name(),
                    1,
                    true));
        addresses.stream()
                .filter(address -> address.getAudience() == ReviewAudience.BOARD)
                .map(ReviewRunRepository.Address::getReviewId)
                .distinct()
                .forEach(review -> eraseTexts(workspaceId, review, ReviewAudience.BOARD));
        // The purge of a workspace retires all of its evidence itself.
        if (trialPractice != null)
            details.retireDetails(
                    workspaceId,
                    addresses.stream()
                            .map(ReviewRunRepository.Address::getReviewId)
                            .distinct()
                            .toList());
    }

    private Optional<String> principal(Command command) {
        long workspace = command.workspaceId();
        var owner = runs.review(workspace, command.runId());
        // A purge can commit before delivery. Only the exact erased run has a durable removal command.
        if (owner.isEmpty()) return command.erase() ? Optional.of("system") : Optional.empty();
        if (!owner.orElseThrow().equals(command.reviewId())) return Optional.empty();
        var review =
                reviews.findByIdAndWorkspaceId(command.reviewId(), workspace).orElseThrow();
        var binding = RuntimeBinding.of(review, command.runId());
        if (!binding.audience().equals(command.audience()) || binding.generation() != command.generation())
            return Optional.empty();
        if (command.erase()) return review.getRuntimePin() == null ? Optional.of("system") : Optional.empty();
        if (!review.isCancelRequested()
                && !review.getStatus().isTerminal()
                && runs.findByWorkspaceIdAndRunId(workspace, command.runId())
                        .filter(r -> r.getEndedAt() != null)
                        .isEmpty()) return Optional.empty();
        return Optional.of(binding.principal());
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void deliver(Command command) {
        var principal = transactions.writeOfWorkspace(command.workspaceId(), () -> principal(command));
        if (principal.isEmpty()) return;
        var reply = client.control(
                command.workspaceId(),
                command.runId(),
                principal.orElseThrow(),
                command.generation(),
                command.audience(),
                command.erase());
        var state = reply.path("value").path("state").asString("");
        if (!reply.path("ok").isBoolean()
                || !reply.path("ok").booleanValue()
                || !(state.equals("absent") || (!command.erase() && state.equals("canceled"))))
            throw new IllegalStateException("The runtime has not confirmed the control request.");
    }
}
