package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.RoleHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Decides whom a practice may review on an item: who holds each role, their AI choice, and the review scope. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewItemCoverage {
    private final PracticeReviewCoverageService scopes;
    private final AccountIdentityQuery identities;
    private final ReviewModelBindings bindings;
    private final ProductItemQuery items;

    /** @param reason why the practice is withheld, or null when it may review the holders */
    record Holders(List<Long> accounts, @Nullable String reason) {}

    /**
     * What every practice of one item review is checked against: who holds each role, and the review scope.
     *
     * @param accounts the eligible holders of each role whose AI choice allows a ready review model
     * @param refused the holders of each role whose AI choice keeps every ready review model from their work
     * @param refusedWriters {@link ReviewWriters#refusing} of the item
     */
    record Covered(
            ItemSnapshot item,
            PracticeReviewCoverageService.Admission admission,
            @Nullable Long repository,
            Map<AboutRole, List<Long>> accounts,
            Map<AboutRole, List<Long>> refused,
            Set<Long> refusedWriters) {
        /** The people whose AI choice keeps a practice about {@code role} from the item. */
        Collection<Long> refusedFor(@Nullable AboutRole role) {
            if (!refusedWriters.isEmpty() || role == null) return refusedWriters;
            return refused.getOrDefault(role, List.of());
        }

        /** The holders of {@code role}, for a practice about it. A practice about nobody has none. */
        Holders holders(@Nullable AboutRole role) {
            // The writer's choice covers their work, also for a practice about somebody else or about nobody.
            if (!refusedWriters.isEmpty()) return new Holders(List.of(), ReviewWithholdings.ROLE_UNAVAILABLE);
            var holders = role == null ? List.<Long>of() : accounts.getOrDefault(role, List.of());
            if (role != null && holders.isEmpty()) return new Holders(holders, missingRoleReason(role));
            var admitted =
                    holders.stream().filter(admission.scope()::admitsPerson).toList();
            boolean inScope = (role == null || !admitted.isEmpty())
                    && admission.admits(
                            repository,
                            item.state().get("baseBranch"),
                            null,
                            ReviewPlanner.hasBaseBranch(item.item().kind()));
            return new Holders(
                    inScope ? admitted : List.of(), inScope ? null : ReviewWithholdings.OUTSIDE_REVIEW_SCOPE);
        }

        private String missingRoleReason(AboutRole role) {
            boolean authoredWork = role == AboutRole.AUTHOR
                    || (role == AboutRole.REVIEWER
                            && ReviewWriters.isReview(item.item().kind()));
            var holders = item.roles().stream()
                    .filter(holder -> holder.role() == role)
                    .toList();
            return authoredWork && !holders.isEmpty() && holders.stream().allMatch(RoleHolder::bot)
                    ? role == AboutRole.REVIEWER ? ReviewWithholdings.BOT_REVIEWER : ReviewWithholdings.BOT_AUTHOR
                    : ReviewWithholdings.ROLE_UNAVAILABLE;
        }
    }

    /** Whether the review scope covers the repository, for a scan of it. */
    boolean admitsRepository(ReviewWorkspace workspace, long itemId) {
        return scopes.admitsRepositoryItem(workspace, itemId);
    }

    /**
     * What {@link #of} reads, but every linked holder of a role counts, whatever they chose about AI. An answer to
     * somebody else must not change with that choice (ADR 0125 decision 1).
     */
    Covered whateverPeopleChose(ReviewWorkspace workspace, ItemSnapshot pinned) {
        var accounts = new EnumMap<AboutRole, List<Long>>(AboutRole.class);
        for (var role : AboutRole.values()) accounts.put(role, accountsOf(pinned, role));
        return new Covered(
                pinned,
                scopes.admission(workspace),
                scopes.repositoryItemId(workspace.id(), pinned.item().itemId()),
                accounts,
                Map.of(),
                Set.of());
    }

    private List<Long> accountsOf(ItemSnapshot pinned, AboutRole role) {
        return pinned.roles().stream()
                .filter(r -> r.human() && r.role() == role)
                .map(r -> identities.resolveAccountId(
                        r.identity().providerId(),
                        r.identity().subject(),
                        r.identity().teamId()))
                .flatMap(Optional::stream)
                .distinct()
                .sorted()
                .toList();
    }

    /** Reads the review scope, the eligible members, the item's repository and its people, once for every practice. */
    Covered of(ReviewWorkspace workspace, ItemSnapshot pinned) {
        var admission = scopes.admission(workspace);
        var accounts = new EnumMap<AboutRole, List<Long>>(AboutRole.class);
        var refused = new EnumMap<AboutRole, List<Long>>(AboutRole.class);
        var excluded = new HashMap<Long, Boolean>();
        for (var role : AboutRole.values()) {
            var holders = accountsOf(pinned, role);
            var refusedHolders = holders.stream()
                    .filter(account -> excluded.computeIfAbsent(
                            account,
                            id -> bindings.choiceExcludesReadyModel(workspace.id(), List.<@Nullable Long>of(id))))
                    .toList();
            refused.put(role, refusedHolders);
            accounts.put(
                    role,
                    holders.stream()
                            .filter(account -> !refusedHolders.contains(account))
                            .filter(admission.eligible()::contains)
                            .toList());
        }
        return new Covered(
                pinned,
                admission,
                scopes.repositoryItemId(workspace.id(), pinned.item().itemId()),
                accounts,
                refused,
                items.refusingWriters(pinned));
    }
}
