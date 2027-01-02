package de.tum.cit.aet.hephaestus.organizations.workspaces.host;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.organizations.workspaces.host.dto.HostPairingApprovalRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.host.dto.HostPairingRefusalRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.host.dto.HostPairingRequestDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * A signed-in member reads an editor's pairing request by its id, as the approval page opens it, approves it by
 * picking the code that the editor shows, or refuses it (ADR 0175 rule 3). The approval names no workspace: the session that
 * the editor then redeems covers every workspace of the member.
 */
@RestController
@ConditionalOnServerRole
@RequestMapping("/user/host-pairings")
@Tag(name = "Account")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class UserHostPairingController {

    private final HostPairingService pairings;

    @RateLimited(RateLimit.HOST_CODE_ENTRY)
    @GetMapping("/{pairingId}")
    @Operation(
            operationId = "getHostPairing",
            summary = "Read an editor's pending pairing request",
            description = "Answers the host kind and label, when the request was made and the three codes to pick from."
                    + " A read spends no attempt.")
    @ApiResponse(
            responseCode = "200",
            description = "The pending request and its three codes",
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
        return pairings.read(pairingId);
    }

    @RateLimited(RateLimit.HOST_CODE_ENTRY)
    @PostMapping("/{pairingId}/approval")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "approveHostPairing",
            summary = "Approve an editor's pairing request by picking its code",
            description = "The editor can then redeem the request once for a session of the caller's account. A wrong"
                    + " pick ends the request and counts against the caller's attempt limit.")
    @ApiResponse(
            responseCode = "401",
            description = "The caller's account is not active (account-not-active)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "No pending request has this id and code (pairing-unavailable). A wrong pick also ends the"
                    + " request.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The signed-in account is not the one the page showed (account-changed), or another change of"
                    + " the caller's account was in progress (concurrent-modification); try again",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = "Too many wrong picks (attempt-limit), or too many requests; Retry-After says when to try"
                    + " again",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public void approve(@PathVariable UUID pairingId, @Valid @RequestBody HostPairingApprovalRequestDTO request) {
        long accountId = requireTheAccountThatThePageShowed(request.expectedAccountId());
        pairings.approve(pairingId, request.userCode(), accountId, CurrentAccount.requireJti());
    }

    @RateLimited(RateLimit.HOST_CODE_ENTRY)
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
            description = "The signed-in account is not the one the page showed (account-changed), or the caller's"
                    + " account is busy (concurrent-modification). Try again.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = "Too many requests; Retry-After says when to try again",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public void refuse(@PathVariable UUID pairingId, @Valid @RequestBody HostPairingRefusalRequestDTO request) {
        long accountId = requireTheAccountThatThePageShowed(request.expectedAccountId());
        pairings.refuse(pairingId, accountId, CurrentAccount.requireJti());
    }

    /**
     * Another tab can sign in as another account after the page rendered, and this request then carries that
     * account's cookie. The check runs before the request is read, so it counts no attempt and changes no row.
     */
    private static long requireTheAccountThatThePageShowed(long expectedAccountId) {
        long accountId = CurrentAccount.requireId();
        if (accountId != expectedAccountId) {
            throw HostPairingRefusedException.accountChanged();
        }
        return accountId;
    }
}
