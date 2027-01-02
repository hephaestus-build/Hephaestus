package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.account.people.People;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.signin.spi.WorkspaceOwnerChangeAssurance;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceElevationContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.exception.InsufficientWorkspacePermissionsException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.exception.LastOwnerRemovalException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.exception.OwnerRoleFollowsNoProviderException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.exception.WorkspaceHasOwnerException;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Loads the facts for a {@link MembershipRequest}, and turns its answer into a stored row or an exception. */
@Component
@RequiredArgsConstructor
class MembershipDecisions {
    private final MembershipRepository memberships;
    private final People accounts;
    private final Clock clock;
    // Only the server role changes roles over HTTP; the other roles never reach a gated change.
    private final ObjectProvider<WorkspaceOwnerChangeAssurance> ownerChangeAssurance;

    @Nullable
    Membership find(Workspace workspace, long accountId) {
        return memberships
                .findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId)
                .orElse(null);
    }

    static MembershipRequest.Answer answer(long accountId, @Nullable Membership member, MembershipRequest.Wish wish) {
        return new MembershipRequest(accountId, member == null ? null : member.place(), wish).answer();
    }

    Membership store(
            Workspace workspace, long accountId, @Nullable Membership existing, MembershipRequest.Change change) {
        var member = existing;
        if (member == null) {
            if (accounts.find(accountId).isEmpty()) throw new EntityNotFoundException("Account", accountId);
            member = new Membership();
            member.setWorkspace(workspace);
            member.setId(new Membership.Id(workspace.getId(), accountId));
        }
        member.become(change.after(), clock.instant());
        return memberships.save(member);
    }

    /** @param change null when the membership stays as it is */
    record Decided(Membership member, MembershipRequest.@Nullable Change change) {}

    /**
     * Answers a person's wish about someone the workspace knows, and throws the refusal. Call it with the workspace
     * that the transaction locked for update, before anything changes.
     */
    Decided decide(Workspace workspace, long accountId, MembershipRequest.Wish wish) {
        var member = find(workspace, accountId);
        return switch (answer(accountId, member, wish)) {
            case MembershipRequest.Refused(var reason) -> throw refusal(reason, workspace, accountId);
            case MembershipRequest.Stays _ -> new Decided(Objects.requireNonNull(member), null);
            case MembershipRequest.Change change -> {
                if (change.recentSignIn()) ownerChangeAssurance.getObject().requireRecentSignIn(workspace.getId());
                yield new Decided(Objects.requireNonNull(member), change);
            }
        };
    }

    /**
     * The person of this request, with the role that they hold now. Call it with the workspace that the transaction
     * locked for update: a change of a role takes the same lock, so it waits until this one is stored. In another
     * workspace than the one that they opened they manage no role.
     */
    MembershipRequest.Actor actor(Workspace workspace) {
        var context = WorkspaceContextHolder.getContext();
        var accountId = CurrentAccount.idOrNull();
        if (context == null || !workspace.getId().equals(context.id()))
            return new MembershipRequest.Actor(accountId, Set.of());
        var roles = Optional.ofNullable(accountId)
                .flatMap(id -> memberships.findStandingRole(workspace.getId(), id))
                .map(Set::of)
                .orElseGet(Set::of);
        if (accountId != null
                && !workspace.isPersonal()
                && SecurityUtils.isSuperAdmin()
                && WorkspaceElevationContext.isElevated(workspace.getId())
                && memberships
                        .holdEmergencyAccess(workspace.getId(), accountId)
                        .equals(WorkspaceElevationContext.grant(workspace.getId()))) {
            roles = Set.of(Membership.WorkspaceRole.ADMIN);
        }
        return new MembershipRequest.Actor(accountId, WorkspaceAdmission.managedRoles(roles));
    }

    MembershipRequest.Owners owners(long workspaceId) {
        return new MembershipRequest.Owners(memberships.findOwnerAccountIds(workspaceId));
    }

    /** The answer that a refusal gives over HTTP. */
    static RuntimeException refusal(MembershipRequest.Refusal reason, Workspace workspace, long accountId) {
        return switch (reason) {
            case UNKNOWN_ACCOUNT -> new EntityNotFoundException("Account", accountId);
            case NO_MEMBERSHIP -> new EntityNotFoundException("Membership", accountId);
            case MAY_NOT_MANAGE_ROLE ->
                new InsufficientWorkspacePermissionsException(
                        workspace.getWorkspaceSlug(), "You cannot manage this role in this workspace.");
            case LAST_OWNER -> new LastOwnerRemovalException(workspace.getDisplayName());
            case OWNER_FOLLOWS_NO_PROVIDER -> new OwnerRoleFollowsNoProviderException(workspace.getWorkspaceSlug());
            case ALREADY_A_MEMBER -> new InvalidInputException("This account is already a member.");
            case HAS_OWNER -> new WorkspaceHasOwnerException(workspace.getDisplayName());
            case NO_ACTIVE_MEMBER ->
                new InvalidInputException("Only a current member with an active account can become the owner.");
        };
    }
}
