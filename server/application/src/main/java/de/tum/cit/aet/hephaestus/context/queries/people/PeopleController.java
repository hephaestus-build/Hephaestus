package de.tum.cit.aet.hephaestus.context.queries.people;

import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.context.queries.people.PeopleService.Reader;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;

@WorkspaceScopedController
@TeamOnly
@PreAuthorize("@workspaceSecure.isMember()")
@RequiredArgsConstructor
@Tag(name = "People", description = "Members of a workspace and the accounts in its connected tools")
public class PeopleController {
    private final PeopleService people;
    private final PeopleAdministration administration;
    private final WorkspaceAccessService access;

    @GetMapping("/people")
    @Operation(
            operationId = "listPeople",
            summary = "List members and accounts that no member linked, by name",
            description = "Workspace admins also get hidden people, and people who left if they ask for them. An"
                    + " instance admin who is not a member of the workspace gets its members and the people whom an"
                    + " admin hid, with only the accounts that they linked. Repeat tool or unlinked to get the people"
                    + " of any of them. unlinked takes a tool and gives the"
                    + " members who have not linked an account on each of its connected servers; only for workspace"
                    + " admins who are members.")
    public CursorPageDTO<PersonDTO> listPeople(
            WorkspaceContext workspace,
            @ParameterObject PeopleService.Filter filter,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "50") int size) {
        return people.page(workspace.id(), reader(), filter, cursor, size);
    }

    @GetMapping("/people/me")
    @Operation(
            operationId = "getMyPerson",
            summary = "Read yourself, with the accounts that you linked and those that you can still link")
    public PersonDTO getMyPerson(WorkspaceContext workspace) {
        return people.me(workspace.id(), reader());
    }

    @GetMapping("/people/{personKey}")
    @Operation(operationId = "getPerson", summary = "Read one person and their accounts")
    public PersonDTO getPerson(WorkspaceContext workspace, @PathVariable String personKey) {
        return people.one(workspace.id(), reader(), personKey);
    }

    @PatchMapping("/people/{personKey}")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_VISIBILITY")
    @RecentSignInExempt(reason = "changes whether a person shows, not what they can reach")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "updatePerson",
            summary = "Hide a person from the members, or show them again",
            description = "A hidden person is in no list and in no activity that members see. Admins still see them.")
    public void updatePerson(
            WorkspaceContext workspace, @PathVariable String personKey, @Valid @RequestBody VisibilityDTO request) {
        administration.hide(workspace.id(), reader(), personKey, request.hidden());
    }

    @PatchMapping("/people/{personKey}/accounts/{accountKey}")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "ACTIVITY_AUTOMATION")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "updatePersonAccount",
            summary = "Mark an account as automated, or take the mark back",
            description = "Refused with 409 if the tool itself says that the account is automated.")
    public void updatePersonAccount(
            WorkspaceContext workspace,
            @PathVariable String personKey,
            @PathVariable String accountKey,
            @Valid @RequestBody AutomationDTO request) {
        administration.markAutomated(workspace.id(), reader(), personKey, accountKey, request.automated());
    }

    @PutMapping("/people/{personKey}/membership")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_ROLE")
    @RequiresRecentSignIn(RequiresRecentSignIn.When.OWNER_CHANGE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "setPersonMembership",
            summary = "Give a member another role, or bring back somebody who left",
            description =
                    "The role stays as you set it: the connected tool no longer changes it. Only an owner gives or"
                            + " takes the owner role, and the last owner keeps it.")
    @ApiResponse(responseCode = "204", description = "The person has this role")
    @ApiResponse(
            responseCode = "403",
            description =
                    "You cannot manage this role, or the change makes, demotes or removes an owner and you have not"
                            + " signed in recently (problem type step-up-required)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public void setPersonMembership(
            WorkspaceContext workspace, @PathVariable String personKey, @Valid @RequestBody MemberRoleDTO request) {
        administration.giveRole(workspace.id(), reader(), personKey, request.role());
    }

    @DeleteMapping("/people/{personKey}/membership/role")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_ROLE")
    @RequiresRecentSignIn(RequiresRecentSignIn.When.OWNER_CHANGE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "resetPersonRole",
            summary = "Let the connected tool decide a member's role again",
            description = "The role stays until the next sync of the organization or group. Refused for an owner.")
    @ApiResponse(responseCode = "204", description = "The connected tool decides the role from the next sync")
    @ApiResponse(
            responseCode = "409",
            description = "The member is an owner, whose role is always set by a person",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public void resetPersonRole(WorkspaceContext workspace, @PathVariable String personKey) {
        administration.followTool(workspace.id(), reader(), personKey);
    }

    @DeleteMapping("/people/{personKey}/membership")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_ROLE")
    @RequiresRecentSignIn(RequiresRecentSignIn.When.OWNER_CHANGE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "removePersonMembership",
            summary = "Remove a member from the workspace",
            description =
                    "Give the person a role to bring them back. The invitation link of the workspace stops working"
                            + " too, and only a new link replaces it.")
    @ApiResponse(responseCode = "204", description = "The person is not a member any more")
    @ApiResponse(
            responseCode = "403",
            description = "You cannot manage this role, or the change removes an owner and you have not signed in"
                    + " recently (problem type step-up-required)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public void removePersonMembership(WorkspaceContext workspace, @PathVariable String personKey) {
        administration.remove(workspace.id(), reader(), personKey);
    }

    private Reader reader() {
        return new Reader(CurrentAccount.requireId(), access.isMemberWithoutElevation(), access.isAdmin());
    }
}
