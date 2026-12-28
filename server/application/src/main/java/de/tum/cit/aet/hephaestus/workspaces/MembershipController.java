package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.access.WorkspaceElevationContext;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.accounts.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.accounts.auth.validation.AccountId;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipSearch.MemberFilter;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.workspaces.dto.AppointOwnerRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.AssignRoleRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.MemberAiChoicesDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.SetMemberHiddenRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceMembershipDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceMembershipDTO.MemberChoiceDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipReviewSelection;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Validated
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/members")
@RequiredArgsConstructor
public class MembershipController {

    private final MembershipService workspaceMembershipService;
    private final MemberAdminQuery adminQuery;
    private final AccountReferenceService accounts;
    private final MembershipReviewSelection selections;
    private final OwnerAppointmentService ownerAppointments;

    @GetMapping("/me")
    @Operation(operationId = "getOwnMembership", summary = "Get your workspace membership")
    public ResponseEntity<WorkspaceMembershipDTO> getCurrentUserMembership(WorkspaceContext context) {
        Membership membership = workspaceMembershipService.getMembership(context.id(), CurrentAccount.requireId());
        WorkspaceRole effectiveRole =
                context.roles().stream().reduce(WorkspaceRole::highest).orElse(membership.getRole());
        if (effectiveRole != WorkspaceRole.OWNER
                && effectiveRole != WorkspaceRole.ADMIN
                && SecurityUtils.isSuperAdmin()) {
            effectiveRole = WorkspaceRole.ADMIN;
        }
        return ResponseEntity.ok(toDTO(context.id(), membership, effectiveRole));
    }

    @DeleteMapping("/me")
    @Operation(
            operationId = "leaveWorkspace",
            summary = "Leave the workspace",
            description =
                    "Ends your own membership. Sync with GitHub or GitLab does not bring it back; a workspace admin"
                            + " can, by giving you a role again. The last owner whose account is active cannot leave.")
    @ApiResponse(responseCode = "204", description = "You left the workspace")
    @ApiResponse(
            responseCode = "409",
            description = "You are the workspace's last owner whose account is active",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_ROLE")
    @RecentSignInExempt(reason = "lowers only the caller's own role; a workspace admin can give it back")
    public ResponseEntity<Void> leaveWorkspace(WorkspaceContext context) {
        workspaceMembershipService.leave(context.id(), CurrentAccount.requireId());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/ai-choices")
    @RequireWorkspaceAdminMembership
    @Operation(
            operationId = "getMemberAiChoices",
            summary = "Count the AI choices of current members with active accounts")
    public MemberAiChoicesDTO aiChoices(WorkspaceContext context) {
        return adminQuery.aiChoices(context.id());
    }

    @GetMapping
    @RequireAtLeastWorkspaceAdmin
    @Operation(
            operationId = "listMemberships",
            summary = "List workspace memberships",
            description = "The list of members is for workspace admins.")
    public ResponseEntity<OffsetPageDTO<WorkspaceMembershipDTO>> listMembers(
            WorkspaceContext context,
            @RequestParam(required = false) @Nullable String q,
            @Parameter(schema = @Schema(type = "string")) @RequestParam(required = false) @Positive @Nullable Long team,
            @Parameter(description = "Only current members whose account is active")
                    @RequestParam(defaultValue = "false")
                    boolean active,
            @RequestParam(defaultValue = "false") boolean hidden,
            @RequestParam(defaultValue = "false") boolean former,
            @RequestParam(defaultValue = "false") boolean withoutTeam,
            @RequestParam(required = false) @Nullable MemberFilter filter,
            @Parameter(schema = @Schema(type = "string")) @RequestParam(required = false) @Positive @Nullable
                    Long accountId,
            @ParameterObject @PageableDefault(size = 50, sort = "joinedAt") Pageable pageable) {
        var listing = adminQuery.adminMembers(
                context.id(), q, team, active, hidden, former, withoutTeam, filter, accountId, pageable);
        var page = listing.page();
        var accountIds = page.getContent().stream()
                .map(member -> Objects.requireNonNull(member.getAccountId()))
                .toList();
        var references = accounts.references(context.id(), accountIds);
        var selectable = selections.selectableAccountIds(context.id(), accountIds);
        var inScope = selections.peopleScopeAdmits(context.id(), selectable);
        var answered = workspaceMembershipService.publicActivityAnswered(context.id(), page.getContent());
        return ResponseEntity.ok(OffsetPageDTO.from(page.map(member -> toDTO(
                member,
                member.getRole(),
                Objects.requireNonNull(references.get(member.getAccountId())),
                selectable.contains(member.getAccountId()),
                inScope.contains(member.getAccountId()),
                answered.get(Objects.requireNonNull(member.getAccountId())),
                listing.choices().get(member.getAccountId())))));
    }

    @PostMapping("/assign")
    @Operation(operationId = "assignMemberRole", summary = "Assign a workspace role")
    @ApiResponse(
            responseCode = "200",
            description = "The member's role",
            content = @Content(schema = @Schema(implementation = WorkspaceMembershipDTO.class)))
    @ApiResponse(
            responseCode = "403",
            description = "The change grants, demotes or removes an owner and the caller has not signed in recently"
                    + " (problem type step-up-required), or the caller cannot manage the role",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_ROLE")
    @RequiresRecentSignIn(RequiresRecentSignIn.When.OWNER_CHANGE)
    public ResponseEntity<WorkspaceMembershipDTO> assignRole(
            WorkspaceContext context, @Valid @RequestBody AssignRoleRequestDTO request) {
        Membership membership =
                workspaceMembershipService.assignRole(context.id(), accountId(request.accountId()), request.role());
        return ResponseEntity.ok(toDTO(context.id(), membership, membership.getRole()));
    }

    @PostMapping("/owner")
    @Operation(
            operationId = "appointWorkspaceOwner",
            summary = "Appoint the owner of a workspace that has none",
            description = "For an instance admin. Makes a current member with an active account the workspace's owner,"
                    + " where no owner has an active account. A closed workspace can get one too.")
    @ApiResponse(responseCode = "204", description = "The member is the workspace's owner")
    @ApiResponse(
            responseCode = "400",
            description = "The account is not a current member of the workspace, or its account is not active",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The workspace has an owner whose account is active",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "403",
            description = "The caller has not signed in recently (problem type step-up-required), or is not an"
                    + " instance admin",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @RequireInstanceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_ROLE")
    @RequiresRecentSignIn(refusal = "WORKSPACE_OWNER_CHANGE")
    public ResponseEntity<Void> appointOwner(
            WorkspaceContext context, @Valid @RequestBody AppointOwnerRequestDTO request) {
        // Only instance-admin authority makes this change. The filter elevates only an instance admin who is not a
        // member, so the route marks the audit row itself for one who is.
        WorkspaceElevationContext.set(context.id());
        ownerAppointments.appoint(context.id(), accountId(request.accountId()));
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/{accountId}/hidden")
    @Operation(operationId = "setMemberHidden", summary = "Change a member’s activity visibility")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_ROLE")
    @RecentSignInExempt(reason = "changes whether a member's activity shows, not what they can reach")
    public ResponseEntity<WorkspaceMembershipDTO> updateMemberVisibility(
            WorkspaceContext context,
            @PathVariable @AccountId String accountId,
            @Valid @RequestBody SetMemberHiddenRequestDTO request) {
        Membership membership =
                workspaceMembershipService.updateMemberVisibility(context.id(), accountId(accountId), request.hidden());
        return ResponseEntity.ok(toDTO(context.id(), membership, membership.getRole()));
    }

    @DeleteMapping("/{accountId}/role-override")
    @Operation(
            operationId = "followProviderRole",
            summary = "Let the provider decide a member's role again",
            description = "Removes a person's decision about the member's role. The next sync of the organization or"
                    + " group roster applies the provider's role. Refused for an owner.")
    @ApiResponse(
            responseCode = "200",
            description = "The member, whose role the provider sets from the next sync",
            content = @Content(schema = @Schema(implementation = WorkspaceMembershipDTO.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The member is an owner, whose role is always set by a person",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_ROLE")
    @RequiresRecentSignIn(RequiresRecentSignIn.When.OWNER_CHANGE)
    public ResponseEntity<WorkspaceMembershipDTO> followProviderRole(
            WorkspaceContext context, @PathVariable @AccountId String accountId) {
        Membership membership = workspaceMembershipService.followProviderRole(context.id(), accountId(accountId));
        return ResponseEntity.ok(toDTO(context.id(), membership, membership.getRole()));
    }

    @DeleteMapping("/{accountId}")
    @Operation(operationId = "removeMember", summary = "Remove a workspace member")
    @ApiResponse(responseCode = "204", description = "Membership removed")
    @ApiResponse(
            responseCode = "403",
            description = "The change grants, demotes or removes an owner and the caller has not signed in recently"
                    + " (problem type step-up-required), or the caller cannot manage the role",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_ROLE")
    @RequiresRecentSignIn(RequiresRecentSignIn.When.OWNER_CHANGE)
    public ResponseEntity<Void> removeMember(WorkspaceContext context, @PathVariable @AccountId String accountId) {
        workspaceMembershipService.removeMembership(context.id(), accountId(accountId));
        return ResponseEntity.noContent().build();
    }

    private static long accountId(String value) {
        return Long.parseLong(value);
    }

    private WorkspaceMembershipDTO toDTO(long workspaceId, Membership member, WorkspaceRole role) {
        long accountId = Objects.requireNonNull(member.getAccountId());
        var selectable = selections.selectableAccountIds(workspaceId, Set.of(accountId));
        return toDTO(
                member,
                role,
                accounts.reference(workspaceId, accountId),
                selectable.contains(accountId),
                selections.peopleScopeAdmits(workspaceId, selectable).contains(accountId),
                workspaceMembershipService
                        .publicActivityAnswered(workspaceId, List.of(member))
                        .get(accountId),
                null);
    }

    private WorkspaceMembershipDTO toDTO(
            Membership member,
            WorkspaceRole role,
            AccountRefDTO account,
            boolean eligible,
            boolean inScope,
            @Nullable Boolean publicActivityAnswered,
            @Nullable MemberChoiceDTO choice) {
        return new WorkspaceMembershipDTO(
                account,
                role,
                role != member.getRole(),
                member.getRoleSource(),
                member.getJoinedAt(),
                member.getLeftAt(),
                member.isHidden(),
                eligible,
                inScope,
                publicActivityAnswered,
                choice);
    }
}
