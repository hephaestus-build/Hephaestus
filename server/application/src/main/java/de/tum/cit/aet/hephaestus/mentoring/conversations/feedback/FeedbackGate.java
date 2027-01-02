package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.StoredWorkReads;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.evidence.WorkDeclarations;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.reviews.requests.WorkspaceReviewScope;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.runs.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductItemQuery;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Whether a session may tell the author of an item on the work what a review found. {@link MaySpeak} has the order. */
@Service
@RequiredArgsConstructor
@ConditionalOnServerRole
public class FeedbackGate {
    private final FeedbackGateRepository basis;
    private final WorkItems work;
    private final ProductItemQuery items;
    private final FeedbackReviews reviews;
    private final Removals removals;
    private final SilentModeQuery silentMode;
    private final StoredWorkReads sources;
    private final Clock clock;
    private final Members members;
    private final WorkDeclarations declarations;

    /** @param version the version of the item that the review read */
    public record Question(long workspaceId, UUID reviewId, long itemId, String version, long author) {}

    private static Members.Work serving(Question question, FeedbackReviews.SendFacts review) {
        return new Members.Work(
                question.workspaceId(),
                new Members.People(Set.of(question.author())),
                ServingUse.STARTED_REVIEW,
                review.requestedAt());
    }

    /**
     * Holds what decides whether a text on the work may reach its author until the caller's transaction ends, so that
     * the next check still holds at the commit. False when somebody changes it now: ask again later.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hold(Question question) {
        return reviews.sendFacts(question.workspaceId(), List.of(question.reviewId())).stream()
                .map(review -> members.mayServeHeld(serving(question, review)))
                .noneMatch(new ServingAnswer.Wait(ServingAnswer.WaitReason.BUSY)::equals);
    }

    /** Why it may not be said on the work now, or null when it may. */
    @Transactional(readOnly = true)
    public @Nullable FeedbackStopReason refusal(Question question) {
        long workspaceId = question.workspaceId();
        long author = question.author();
        var review = reviews.sendFacts(workspaceId, List.of(question.reviewId())).stream()
                .findFirst()
                .orElse(null);
        var policy = basis.policy(workspaceId, author).orElse(null);
        var answer = review == null ? null : members.mayServe(serving(question, review));
        var stop = answer == null ? null : MaySpeak.answerRefusal(answer);
        // The usual scope covers every repository, so it needs no read of the work.
        boolean inScope = policy != null
                && !policy.getDeparted()
                && stop != FeedbackStopReason.OUTSIDE_CURRENT_SCOPE
                && WorkspaceReviewScope.admitsPerson(policy.getPeopleScope(), policy.getSelected())
                && (policy.getRepositoryScope() == ReviewScopeMode.ALL
                        || reviews.admitsWork(workspaceId, question.reviewId()));
        var facts = new MaySpeak.Facts(
                review == null || answer == null ? null : new MaySpeak.Review(review.status(), review.origin(), answer),
                policy != null,
                // The number rises only when an admin turns shared conversations off, so turning them on releases no
                // comment from before.
                policy != null && review != null && review.rolloutRevision() != policy.getSharedTimesOff(),
                inScope,
                policy != null && policy.getDeliveryEnabled(),
                policy != null && !policy.getSharedOn());
        return MaySpeak.refusal(facts, new MaySpeak.Reads() {
            @Override
            public boolean workspaceOff() {
                var forNobody =
                        new Members.Work(workspaceId, new Members.Nobody(), ServingUse.STARTED_REVIEW, clock.instant());
                return !(members.mayServe(forNobody) instanceof ServingAnswer.Go);
            }

            @Override
            public boolean personRemoved() {
                return removals.removedAccounts(Set.of(author)).contains(author);
            }

            @Override
            public MaySpeak.Work work() {
                return currentWork(workspaceId, question.itemId());
            }

            @Override
            public Currentness version() {
                return items.find(workspaceId, question.itemId())
                        .map(item -> items.compareRevision(item, new ItemVersion(question.version(), null)))
                        .orElse(Currentness.STALE);
            }

            @Override
            public boolean workRefusedForNow() {
                return items.find(workspaceId, question.itemId())
                        .filter(items::refusedForNow)
                        .isPresent();
            }

            @Override
            public boolean takesComments() {
                var declared = declarations
                        .selected(workspaceId, Set.of(question.itemId()))
                        .get(question.itemId());
                return declared != null && declarations.commentsOn(declared.kind());
            }

            @Override
            public boolean silentMode() {
                return silentMode.isSilentModeEngaged();
            }
        });
    }

    /** The work as it is now, or why it cannot be read: removed, no longer visible, or without consent. */
    private MaySpeak.Work currentWork(long workspaceId, long itemId) {
        var rows = work.items(workspaceId, Set.of(itemId));
        if (rows.size() != 1 || rows.getFirst().removedAt() != null)
            return new MaySpeak.Work.Unavailable(FeedbackStopReason.ITEM_GONE);
        var row = rows.getFirst();
        var ref = new ItemRef(workspaceId, row.id(), new ItemKind(row.kind()), row.connectionId());
        var matching = sources.pins(ref);
        if (matching.isEmpty()) return new MaySpeak.Work.Unavailable(FeedbackStopReason.ITEM_NOT_VISIBLE);
        try {
            return new MaySpeak.Work.Read(matching.orElseThrow().pin(ref, null).state());
        } catch (ItemCaptureException unavailable) {
            return switch (unavailable.code()) {
                case ITEM_REMOVED -> new MaySpeak.Work.Unavailable(FeedbackStopReason.ITEM_GONE);
                // Work whose source is not ready, such as a Slack thread whose words are not stored yet, cannot be
                // seen now.
                case ITEM_NOT_VISIBLE, SOURCE_NOT_READY ->
                    new MaySpeak.Work.Unavailable(FeedbackStopReason.ITEM_NOT_VISIBLE);
                case CONSENT_WITHHELD -> new MaySpeak.Work.Unavailable(FeedbackStopReason.CONSENT_WITHHELD);
                default -> throw unavailable;
            };
        }
    }
}
