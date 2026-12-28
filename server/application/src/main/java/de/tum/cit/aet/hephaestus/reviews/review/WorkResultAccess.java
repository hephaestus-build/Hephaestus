package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** A current author can read results about the work itself. The result still needs its evidence check. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class WorkResultAccess {
    // The thread source uses AUTHOR for every reply. A reply alone gives no access to the whole thread.
    private static final Set<String> AUTHORED = Set.of("scm.pull_request", "scm.issue", "docs.document");
    private final ProductItemQuery items;
    private final AccountIdentityQuery identities;
    private final StandingWorkspaceAccess access;
    private final WorkItems work;

    Long[] possibleItems(long workspaceId, long account) {
        var subjects = identities.activeLinksForAccount(account).stream()
                .map(AccountIdentityQuery.IdentityView::providerUserKey)
                .distinct()
                .toArray(String[]::new);
        return subjects.length == 0
                ? new Long[0]
                : work.possibleAuthoredItems(workspaceId, subjects).toArray(Long[]::new);
    }

    boolean isAuthor(long workspaceId, long itemId, long account) {
        if (!access.isMember(workspaceId, account)) return false;
        var item = items.find(workspaceId, itemId)
                .filter(ref -> AUTHORED.contains(ref.kind().value()));
        if (item.isEmpty()) return false;
        try {
            var snapshot = items.pin(item.orElseThrow(), null);
            if (!snapshot.item().equals(item.orElseThrow())) return false;
            return snapshot.roles().stream()
                    .filter(holder -> holder.human() && holder.role() == AboutRole.AUTHOR)
                    .map(holder -> holder.identity())
                    .anyMatch(identity -> identities
                            .resolveActiveAccountId(identity.providerId(), identity.subject(), identity.teamId())
                            .filter(id -> id == account)
                            .isPresent());
        } catch (ItemCaptureException unavailable) {
            return false;
        }
    }
}
