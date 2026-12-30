package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.auth.validation.AccountId;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceElevationContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.workspaces.dto.AppointOwnerRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.AssignRoleRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.SetMemberHiddenRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceMembershipDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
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
    private final MembershipViews views;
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
        return ResponseEntity.ok(views.one(context.id(), membership, effectiveRole));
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

    @GetMapping("/{accountId}")
    @RequireAtLeastWorkspaceAdmin
    @Operation(operationId = "getWorkspaceMembership", summary = "Read a workspace membership")
    public WorkspaceMembershipDTO getWorkspaceMembership(
            WorkspaceContext context, @PathVariable @AccountId String accountId) {
        var member = workspaceMembershipService.getMembership(context.id(), accountId(accountId));
        return views.one(context.id(), member, member.getRole());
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
            @ParameterObject @PageableDefault(size = 50, sort = "joinedAt") Pageable pageable) {
        return ResponseEntity.ok(OffsetPageDTO.from(views.page(
                context.id(), workspaceMembershipService.listMembers(context.id(), q, team, active, pageable))));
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
        return ResponseEntity.ok(views.one(context.id(), membership, membership.getRole()));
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
        return ResponseEntity.ok(views.one(context.id(), membership, membership.getRole()));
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
        return ResponseEntity.ok(views.one(context.id(), membership, membership.getRole()));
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
}
