package de.tum.cit.aet.hephaestus.project;

import de.tum.cit.aet.hephaestus.core.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The host's own grant (ADR 0166). The host chain has checked the grant before a handler runs, so each handler takes
 * its scope from the {@link HostGrantPrincipal} alone.
 */
@RestController
@ConditionalOnServerRole
@RequestMapping("/host")
@Tag(name = "Host")
@SecurityRequirement(name = "hostGrant")
@RequiredArgsConstructor
public class HostGrantController {

    private final HostGrantAuthenticator authenticator;

    @DeleteMapping("/grant")
    @RecentSignInExempt(reason = "A host ends its own team grant; it holds no session, and pairing again undoes it")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "disconnectHostGrant",
            summary = "Disconnect this host",
            description = "Ends the team grant that the request carries. Every later request with it is refused.")
    public void disconnect(@AuthenticationPrincipal HostGrantPrincipal grant) {
        authenticator.end(grant.accountId(), grant.grantId());
    }
}
