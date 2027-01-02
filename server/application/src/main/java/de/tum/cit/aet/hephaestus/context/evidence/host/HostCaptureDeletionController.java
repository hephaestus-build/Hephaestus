package de.tum.cit.aet.hephaestus.context.evidence.host;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.BoardCaptures;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * An editor host deletes a board that its person captured. The route names no workspace, because the person can have
 * left the workspace, and the board is still theirs.
 */
@RestController
@ConditionalOnServerRole
@RequestMapping("/host/captures")
@Tag(name = "Host")
@SecurityRequirement(name = "hostSession")
@RequiredArgsConstructor
public class HostCaptureDeletionController {
    private final BoardCaptures captures;

    @RateLimited(RateLimit.HOST_SUBMISSION)
    @DeleteMapping("/{sourceKey}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RecentSignInExempt(
            reason =
                    "an editor session has no sign-in to renew; it removes only a board of the person themselves and what"
                            + " its reviews found")
    @Operation(
            operationId = "deleteHostCapture",
            summary = "Delete a board you captured",
            description = "Deletes every version of the board with this key that the session's account sent, in each"
                    + " workspace, also after the account left the workspace. Its reviews show no observations from then"
                    + " on, and an hourly job deletes them. A board that is already deleted, an unknown key and another"
                    + " person's key give the same answer.")
    @ApiResponse(responseCode = "204", description = "The account holds no board with this key")
    @ApiResponse(
            responseCode = "401",
            description = "The session is not valid (grant-invalid)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "Another change is in progress, and nothing was deleted (submission-busy)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = "This account sent too many requests. Retry-After says when to send again.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public void delete(@Parameter(description = "The key that the submission carried") @PathVariable UUID sourceKey) {
        captures.delete(PersonAct.fromPrincipal(), sourceKey);
    }
}
