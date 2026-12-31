package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.web.MentoringCopy;
import de.tum.cit.aet.hephaestus.reviews.result.dto.PracticeLabels;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewRequestOutcomeDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQuestion;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequestStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ActingItems;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.RoleHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewRequestService {
    private final ProductItemQuery items;
    private final AccountIdentityQuery identities;
    private final WorkspaceAccessService access;
    private final ReviewService reviews;
    private final WorkspaceMemberships memberships;
    private final WorkspaceAdminAssurance adminAssurance;
    private final ItemDescriptorRegistry descriptors;
    private final ReviewRequestAdmission admission;
    private final ReviewRequestTransactions transactions;
    private final ActingItems acting;

    public boolean mayRequest(long workspaceId, ItemSnapshot snapshot, long accountId) {
        return mayRequest(workspaceId, snapshot, accountId, access::isAdmin);
    }

    private boolean mayRequest(long workspaceId, ItemSnapshot snapshot, long accountId, BooleanSupplier admin) {
        if (snapshot.item().workspaceId() != workspaceId) return false;
        // Own work first: only the admin fallback carries the admin passkey policy.
        return snapshot.roles().stream()
                        .filter(RoleHolder::human)
                        .filter(r -> r.role() == AboutRole.AUTHOR || r.role() == AboutRole.ASSIGNEE)
                        .anyMatch(r -> identities
                                .resolveActiveAccountId(
                                        r.identity().providerId(),
                                        r.identity().subject(),
                                        r.identity().teamId())
                                .filter(id -> id == accountId)
                                .isPresent())
                || admin.getAsBoolean();
    }

    /** Runs with no transaction: the pins and source reads fetch from the provider. */
    public ReviewRequestOutcomeDTO request(long workspaceId, long itemId, long accountId, @Nullable String question) {
        return request(
                workspaceId,
                itemId,
                accountId,
                this::assuredAdmin,
                null,
                null,
                List.of(),
                question == null || question.isBlank() ? null : new ReviewQuestion(question.strip(), List.of()));
    }

    // A browser request for another person's work uses admin authority, so it needs the admin passkey proof.
    private boolean assuredAdmin() {
        if (!access.isAdmin()) return false;
        adminAssurance.require(true);
        return true;
    }

    /**
     * A request a provider comment makes. The provider names the commenter, so they must be a current member of the
     * workspace through the account that identity is linked to; admin standing comes from that membership, since no
     * session can lend elevation. The comment id keys the request, so a redelivered comment returns its review.
     */
    public ReviewRequestOutcomeDTO requestByComment(
            long workspaceId,
            long itemId,
            PersonIdentity commenter,
            UUID requestKey,
            ReviewRequest.CommentAnswer answer) {
        long accountId = identities
                .resolveActiveAccountId(commenter.providerId(), commenter.subject(), commenter.teamId())
                .orElseThrow(() -> new AccessForbiddenException("The commenter has no linked account."));
        var role = memberships
                .activeRole(workspaceId, accountId)
                .orElseThrow(() -> new AccessForbiddenException("The commenter is not a member of this workspace."));
        return request(
                workspaceId,
                itemId,
                accountId,
                () -> role.isAtLeast(Membership.WorkspaceRole.ADMIN),
                requestKey,
                answer,
                List.of(),
                null);
    }

    public ReviewRequestOutcomeDTO again(long workspaceId, long itemId, long accountId, long practiceId, UUID target) {
        return request(workspaceId, itemId, accountId, () -> false, target, null, List.of(practiceId), null);
    }

    private ReviewRequestOutcomeDTO request(
            long workspaceId,
            long requestedItemId,
            long accountId,
            BooleanSupplier admin,
            @Nullable UUID requestKey,
            ReviewRequest.@Nullable CommentAnswer answer,
            List<Long> practices,
            @Nullable ReviewQuestion question) {
        var item = toReview(workspaceId, requestedItemId);
        try {
            var pinned = check(item, accountId, admin);
            var id = reviews.request(asked(pinned, accountId)
                    .practiceIds(practices)
                    .question(question)
                    .requestKey(requestKey)
                    .requestDigest(
                            requestKey == null
                                    ? null
                                    : CanonicalDigest.sha256Hex(requestedItemId + ":" + accountId
                                            + (practices.isEmpty() ? "" : ":" + practices.getFirst())))
                    .commentAnswer(answer)
                    .build());
            return new ReviewRequestOutcomeDTO(ReviewRequestStatus.SUBMITTED, id, null);
        } catch (ReviewRequestRefused refused) {
            return new ReviewRequestOutcomeDTO(ReviewRequestStatus.REFUSED, null, refused.reason());
        }
    }

    /**
     * Why a request that the reader makes now would be refused, as one sentence for them; empty when they can make it.
     * It starts with the checks of {@link #request(long, long, long, String)}, then {@link ReviewRequestAdmission#requireAdmissible}.
     * It records nothing and asks for no passkey. It runs with no transaction, as the request does, because a refusal
     * would roll the caller's back.
     */
    public Optional<String> refusal(ItemRef item, long accountId) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("The check of a review request runs only outside a database transaction");
        try {
            var pinned = check(toReview(item.workspaceId(), item.itemId()), accountId, access::isAdmin);
            var request = asked(pinned, accountId).build();
            transactions.read(() -> {
                admission.requireAdmissible(request, pinned);
                return true;
            });
            return Optional.empty();
        } catch (ReviewRequestRefused refused) {
            return Optional.of(sentence(refused.reason()));
        } catch (ReviewRequestRejected rejected) {
            return Optional.of(Objects.requireNonNull(rejected.getBody().getDetail()));
        } catch (AccessForbiddenException | ItemCaptureException unavailable) {
            // One sentence for both. An admin who reads why the work cannot be read could learn a writer's AI choice.
            return Optional.of(MentoringCopy.text("review-context.request-not-allowed"));
        }
    }

    /** In the reader's own words where the reason is about them. */
    private static String sentence(ReviewRequestReason reason) {
        return switch (reason) {
            case MEMBER_AI_DECLINED -> ReviewRefusal.OWN_AI_CHOICE.label().text();
            case REQUESTER_QUOTA_EXHAUSTED -> ReviewRequestAdmission.OWN_QUOTA_EXHAUSTED;
            default -> PracticeLabels.reviewRequestReason(reason).text();
        };
    }

    /** Admission refuses the item that is asked for when the connection that acts has not imported it. */
    private ItemRef toReview(long workspaceId, long requestedItemId) {
        return items.require(
                workspaceId, acting.of(workspaceId, requestedItemId).orElse(requestedItemId));
    }

    private static ReviewRequest.ReviewRequestBuilder asked(ItemSnapshot pinned, long accountId) {
        return ReviewRequest.builder()
                .workspaceId(pinned.item().workspaceId())
                .itemId(pinned.item().itemId())
                .kind(ReviewKind.ITEM)
                .version(pinned.version())
                .origin(ReviewOrigin.REQUEST)
                .requestedById(accountId)
                .practiceIds(List.of());
    }

    /** The work as it is now, when the workspace, the access of the person and their own AI choice allow the request. */
    private ItemSnapshot check(ItemRef item, long accountId, BooleanSupplier admin) {
        long workspaceId = item.workspaceId();
        // A kind without roles has nobody to review. Refuse it before the access check (422).
        if (descriptors.descriptorFor(item.kind()).map(d -> d.roles().isEmpty()).orElse(true))
            throw new ReviewRequestRejected(ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.NO_PRACTICE);
        // What stops everybody comes first, then who may ask, then the choice of the person who asks, and then the
        // rest.
        // In any other order the answer tells the choices of the people apart (ADR 0125 decision 1).
        admission.refusalOfTheWorkspace(workspaceId).ifPresent(reason -> {
            throw new ReviewRequestRefused(reason);
        });
        var pinned = pin(item, admin);
        requireAllowed(mayRequest(workspaceId, pinned, accountId, admin));
        if (items.refusingWriters(pinned).contains(accountId)) throw ReviewPlanner.ownAiChoiceRefusal();
        return pinned;
    }

    /**
     * The pin names the people of the work, so a pin that fails leaves open whose work it is. Where it can fail for a
     * writer's AI choice, only an admin reads why it failed.
     */
    private ItemSnapshot pin(ItemRef item, BooleanSupplier admin) {
        try {
            return items.pin(item, null);
        } catch (ItemCaptureException unavailable) {
            if (items.pinReadsAiChoices(item)) requireAllowed(admin.getAsBoolean());
            throw unavailable;
        }
    }

    private static void requireAllowed(boolean allowed) {
        if (!allowed) throw new AccessForbiddenException(MentoringCopy.text("review-context.request-not-allowed"));
    }
}
