package de.tum.cit.aet.hephaestus.accounts.sessions.clientsession;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.ClientSessionController.ClientRefreshRequestDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * An editor host renews or ends its session (ADR 0175). Like the other installed-client doors, each route takes a
 * refresh secret in its body and no cookie: the host chain refuses a request that carries the session cookie before
 * this runs, and any origin may call it, because a plugin iframe has the origin {@code null}.
 */
@RestController
@ConditionalOnServerRole
@RequestMapping("/host/session")
@Tag(name = "Host")
@SecurityRequirements
@PreAuthorize("permitAll()")
public class HostSessionController {

    /**
     * What a host holds after a refresh. {@code refreshToken} is absent when the previous secret came again within the
     * rotation grace: the secret is unchanged, and the host keeps the newest one that it has stored.
     */
    public record HostSessionRefreshDTO(
            @NonNull String accessToken,
            @NonNull Instant accessTokenExpiresAt,

            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable
            String refreshToken,

            @NonNull Instant sessionExpiresAt) {
        @Override
        public String toString() {
            return "HostSessionRefreshDTO[accessToken=***, accessTokenExpiresAt=" + accessTokenExpiresAt
                    + ", refreshToken=***, sessionExpiresAt=" + sessionExpiresAt + "]";
        }
    }

    private final ClientSessionService sessions;

    public HostSessionController(ClientSessionService sessions) {
        this.sessions = sessions;
    }

    @RateLimited(RateLimit.HOST_SESSION)
    @PostMapping("/refresh")
    @Operation(
            operationId = "refreshHostSession",
            summary = "Rotate the host session's access token and refresh secret",
            description = "The session ends 30 days after its last refresh and 90 days after pairing. A refresh secret"
                    + " that an earlier refresh replaced ends the session, except the one that the last refresh"
                    + " replaced, for 60 seconds: that answers a new access token and no refresh secret, and the secret"
                    + " does not rotate. The host then keeps the newest secret that it has stored.")
    @ApiResponse(
            responseCode = "200",
            description = "Rotated, or an access token only: without refreshToken, the secret is unchanged",
            content = @Content(schema = @Schema(implementation = HostSessionRefreshDTO.class)))
    @ApiResponse(
            responseCode = "401",
            description = "The session has ended, or the secret is unknown. Pair again.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = "This address sent too many editor-host session requests (rate-limited)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<HostSessionRefreshDTO> refresh(
            @Valid @RequestBody ClientRefreshRequestDTO body, HttpServletRequest request) {
        return switch (sessions.refreshHost(body.refreshToken(), request)) {
            case ClientSessionService.Refresh.Issued issued ->
                tokens(new HostSessionRefreshDTO(
                        issued.tokens().accessToken(),
                        issued.tokens().accessTokenExpiresAt(),
                        issued.tokens().refreshToken(),
                        issued.tokens().sessionExpiresAt()));
            case ClientSessionService.Refresh.AccessOnly access ->
                tokens(new HostSessionRefreshDTO(
                        access.accessToken(), access.accessTokenExpiresAt(), null, access.sessionExpiresAt()));
            case ClientSessionService.Refresh.Refused refused ->
                throw new ErrorResponseException(
                        HttpStatus.UNAUTHORIZED,
                        ProblemType.GRANT_INVALID.problem(
                                HttpStatus.UNAUTHORIZED,
                                "Sign-in not valid",
                                "This editor's sign-in is no longer valid."),
                        null);
        };
    }

    private static ResponseEntity<HostSessionRefreshDTO> tokens(HostSessionRefreshDTO body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    @RateLimited(RateLimit.HOST_SESSION)
    @PostMapping("/logout")
    @Operation(
            operationId = "logoutHostSession",
            summary = "End the host session its refresh secret belongs to",
            description = "Takes the current secret or one that a refresh replaced. A secret of another kind of client"
                    + " and an unknown secret end nothing, and answer the same.")
    @ApiResponse(responseCode = "204", description = "Signed out, or the secret was unknown")
    @ApiResponse(
            responseCode = "429",
            description = "This address sent too many editor-host session requests (rate-limited)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> logout(@Valid @RequestBody ClientRefreshRequestDTO body) {
        sessions.logoutHost(body.refreshToken());
        return ResponseEntity.noContent().build();
    }
}
