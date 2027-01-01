package de.tum.cit.aet.hephaestus.organizations.workspaces.host;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.organizations.workspaces.host.dto.CreateHostPairingRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.host.dto.HostPairingDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.host.dto.HostPairingPendingDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.host.dto.HostSessionDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.host.dto.RedeemHostPairingRequestDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * The host creates and redeems a pairing request without a credential (ADR 0166 rule 2). The host chain admits these
 * routes without one and ignores an {@code Authorization} header that a host still sends from an ended session.
 */
@RestController
@ConditionalOnServerRole
@RequestMapping("/host/pairings")
@Tag(name = "Host")
@SecurityRequirements
@PreAuthorize("permitAll()")
@RequiredArgsConstructor
public class HostPairingController {

    private final HostPairingService pairings;
    private final HostPairingRedemption redemption;

    @RateLimited(RateLimit.HOST_PAIRING)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(
            operationId = "createHostPairing",
            summary = "Ask a member to pair this host",
            description = "Answers a request that lives 5 minutes and the code the host shows. The host opens the"
                    + " pairing page of Hephaestus with the request id, never the code. There the member picks that"
                    + " code among three.")
    @ApiResponse(
            responseCode = "400",
            description = "The kind is not an editor host, or the label, the code challenge or its method is not valid",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = "Too many pairing requests from this address; Retry-After says when to try again",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public HostPairingDTO create(@Valid @RequestBody CreateHostPairingRequestDTO request) {
        if (!request.clientKind().isEditorHost()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The kind is not an editor host.");
        }
        return pairings.create(request.clientKind(), request.deviceLabel(), request.codeChallenge());
    }

    @RateLimited(RateLimit.HOST_SESSION)
    @PostMapping("/{pairingId}/session")
    @Operation(
            operationId = "redeemHostPairing",
            summary = "Redeem an approved pairing for a host session",
            description = "Redeems the request once. The session covers every workspace of the member who approved it."
                    + " With the right verifier, a pending approval answers 202 with status PENDING: ask again after 5"
                    + " seconds. The same applies when the account is changing (409).",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true))
    @ApiResponse(
            responseCode = "200",
            description = "The pairing was redeemed for a session",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = HostSessionDTO.class)))
    @ApiResponse(
            responseCode = "202",
            description = "The member has not approved the pairing yet. Ask again after 5 seconds.",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = HostPairingPendingDTO.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The pairing is unavailable (pairing-unavailable)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The account is changing (concurrent-modification)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = "Too many requests from this address (rate-limited). Retry-After tells when to try again.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<?> redeem(
            @PathVariable UUID pairingId,
            @Valid @RequestBody(required = false) @Nullable RedeemHostPairingRequestDTO request,
            HttpServletRequest http) {
        return redemption
                .redeem(pairingId, request == null ? null : request.verifier(), http)
                .<ResponseEntity<?>>map(session ->
                        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(session))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.ACCEPTED)
                        .cacheControl(CacheControl.noStore())
                        .body(HostPairingPendingDTO.PENDING));
    }
}
