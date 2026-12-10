package de.tum.cit.aet.hephaestus.project;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.project.dto.CreateHostPairingRequestDTO;
import de.tum.cit.aet.hephaestus.project.dto.HostPairingDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * An editor host's pairing request (ADR 0166 rule 2). The host has no credential yet, so the host chain admits this
 * route without one and ignores an {@code Authorization} header that a host still sends from an ended grant.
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

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(
            operationId = "createHostPairing",
            summary = "Ask a member to pair this host",
            description = "Answers a code that lives 5 minutes. The host shows it and opens the pairing page of"
                    + " Hephaestus without it. The member types the code there.")
    @ApiResponse(
            responseCode = "400",
            description = "The host kind, the code challenge or its method is not valid",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = "Too many pairing requests from this address; Retry-After says when to try again",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public HostPairingDTO create(@Valid @RequestBody CreateHostPairingRequestDTO request) {
        return pairings.create(request.hostKind(), request.codeChallenge());
    }
}
