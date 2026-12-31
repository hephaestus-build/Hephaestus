package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceElevationContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.workspaces.dto.AppointOwnerRequestDTO;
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

    @GetMapping
    @RequireAtLeastWorkspaceAdmin
    @Operation(
            operationId = "listMemberships",
            summary = "List workspace memberships",
            description = "The list of members is for workspace admins.")
    public ResponseEntity<OffsetPageDTO<WorkspaceMembershipDTO>> listMembers(
            WorkspaceContext context,
            @RequestParam(required = false) @Nullable String q,
            @Parameter(description = "The id of a GitHub team that you can see", schema = @Schema(type = "string"))
                    @RequestParam(required = false)
                    @Positive
                    @Nullable
                    Long team,
            @Parameter(description = "Only current members whose account is active")
                    @RequestParam(defaultValue = "false")
                    boolean active,
            @ParameterObject @PageableDefault(size = 50, sort = "joinedAt") Pageable pageable) {
        return ResponseEntity.ok(OffsetPageDTO.from(views.page(
                context.id(), workspaceMembershipService.listMembers(context.id(), q, team, active, pageable))));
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

    private static long accountId(String value) {
        return Long.parseLong(value);
    }
}
