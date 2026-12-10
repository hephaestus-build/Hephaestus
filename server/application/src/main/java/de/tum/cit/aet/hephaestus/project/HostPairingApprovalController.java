package de.tum.cit.aet.hephaestus.project;

import de.tum.cit.aet.hephaestus.core.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.project.dto.HostPairingApprovalRequestDTO;
import de.tum.cit.aet.hephaestus.workspace.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;

/** A member approves an editor's pairing request for one of their team projects in this workspace (ADR 0166 rule 3). */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/host-pairings")
@RequiredArgsConstructor
public class HostPairingApprovalController {

    private final HostPairingService pairings;

    @PostMapping("/{pairingId}/approval")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "approveHostPairing",
            summary = "Approve an editor's pairing request for one team project",
            description = "The editor can then redeem the request once for a team grant. A wrong pick ends the request"
                    + " and counts against the caller's attempt limit.")
    @ApiResponse(
            responseCode = "401",
            description = "The caller's account is not active (account-not-active)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "No pending request has this id and code, the workspace is not active, or the caller is not a"
                    + " current member of the team (pairing-unavailable). A wrong pick also ends the request.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "Another change of the caller's account was in progress (concurrent-modification); try again",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = "Too many wrong picks (attempt-limit), or too many requests; Retry-After says when to try"
                    + " again",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public void approve(
            WorkspaceContext workspace,
            @PathVariable UUID pairingId,
            @Valid @RequestBody HostPairingApprovalRequestDTO request) {
        pairings.approve(
                workspace.id(),
                pairingId,
                request.userCode(),
                request.teamId(),
                CurrentAccount.requireId(),
                CurrentAccount.requireJti());
    }
}
