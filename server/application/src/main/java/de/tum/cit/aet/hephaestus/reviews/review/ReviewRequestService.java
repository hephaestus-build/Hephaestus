package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.MentoringCopy;
import de.tum.cit.aet.hephaestus.practices.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewRequestOutcomeDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequestStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.work.framework.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.RoleHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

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
    public ReviewRequestOutcomeDTO request(long workspaceId, long itemId, long accountId) {
        return request(workspaceId, itemId, accountId, this::assuredAdmin, null, null);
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
                answer);
    }

    private ReviewRequestOutcomeDTO request(
            long workspaceId,
            long itemId,
            long accountId,
            BooleanSupplier admin,
            @Nullable UUID requestKey,
            ReviewRequest.@Nullable CommentAnswer answer) {
        var item = items.require(workspaceId, itemId);
        // An item review is about a role holder. A kind without roles, such as a repository, has nobody to review, and
        // its pin would fetch the repository for nothing. The refusal precedes the access check: 422, not 403.
        if (descriptors.descriptorFor(item.kind()).map(d -> d.roles().isEmpty()).orElse(true))
            throw new ReviewRequestRejected(ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.NO_PRACTICE);
        var pinned = items.pin(item, null);
        if (!mayRequest(workspaceId, pinned, accountId, admin))
            throw new AccessForbiddenException(MentoringCopy.text("review-context.request-not-allowed"));
        try {
            var id = reviews.request(ReviewRequest.builder()
                    .workspaceId(workspaceId)
                    .itemId(itemId)
                    .kind(ReviewKind.ITEM)
                    .version(pinned.version())
                    .origin(ReviewOrigin.REQUEST)
                    .requestedById(accountId)
                    .requestKey(requestKey)
                    .requestDigest(requestKey == null ? null : CanonicalDigest.sha256Hex(itemId + ":" + accountId))
                    .practiceIds(List.of())
                    .commentAnswer(answer)
                    .build());
            return new ReviewRequestOutcomeDTO(ReviewRequestStatus.SUBMITTED, id, null);
        } catch (ReviewRequestRefused refused) {
            return new ReviewRequestOutcomeDTO(ReviewRequestStatus.REFUSED, null, refused.reason());
        }
    }
}
