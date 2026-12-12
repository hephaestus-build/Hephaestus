package de.tum.cit.aet.hephaestus.project;

import de.tum.cit.aet.hephaestus.core.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.project.dto.HostPairingRequestDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * A signed-in member reads an editor's pairing request by its id, as the approval page opens it, or refuses it (ADR
 * 0175 rule 3). Approval names a workspace, so it lives with the workspace routes.
 */
@RestController
@ConditionalOnServerRole
@RequestMapping("/user/host-pairings")
@Tag(name = "Account")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class UserHostPairingController {

    private final HostPairingService pairings;

    @GetMapping("/{pairingId}")
    @Operation(
            operationId = "getHostPairing",
            summary = "Read an editor's pending pairing request",
            description = "Answers the host kind, when the request was made, the three codes to pick from, and the"
                    + " caller's current team projects. A read spends no attempt.")
    @ApiResponse(
            responseCode = "200",
            description = "The pending request, its three codes and the caller's current team projects",
            content = @Content(schema = @Schema(implementation = HostPairingRequestDTO.class)))
    @ApiResponse(
            responseCode = "404",
            description = "No pending request has this id (pairing-unavailable)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = "Too many requests; Retry-After says when to try again",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public HostPairingRequestDTO read(@PathVariable UUID pairingId) {
        return pairings.read(CurrentAccount.requireId(), pairingId);
    }

    @PostMapping("/{pairingId}/refusal")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "refuseHostPairing",
            summary = "Refuse an editor's pairing request",
            description = "Deletes the pending request, so the editor gets no grant. It needs no code and spends no"
                    + " attempt.")
    @ApiResponse(
            responseCode = "401",
            description = "The caller's account is not active (account-not-active)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "No pending request has this id or the caller's session ended (pairing-unavailable)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The caller's account is busy (concurrent-modification). Try again.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = "Too many requests; Retry-After says when to try again",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public void refuse(@PathVariable UUID pairingId) {
        pairings.refuse(pairingId, CurrentAccount.requireId(), CurrentAccount.requireJti());
    }
}
