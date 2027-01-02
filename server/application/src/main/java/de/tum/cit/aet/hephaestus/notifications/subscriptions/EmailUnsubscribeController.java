package de.tum.cit.aet.hephaestus.notifications.subscriptions;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.net.URI;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@ConditionalOnServerRole
@WorkspaceAgnostic("An opaque token turns off one subscription of one account; it reads no workspace data")
@PreAuthorize("permitAll()")
@RecentSignInExempt(reason = "RFC 8058 unsubscribe must work without an authenticated session")
@Tag(name = "Notification preferences")
public class EmailUnsubscribeController {
    private final NotificationSubscriptionService subscriptions;

    private final EmailUnsubscribeLinks links;

    public EmailUnsubscribeController(NotificationSubscriptionService subscriptions, EmailUnsubscribeLinks links) {
        this.links = links;
        this.subscriptions = subscriptions;
    }

    @RateLimited(RateLimit.OPEN_REQUEST)
    @GetMapping("/notifications/unsubscribe/{token}")
    @ResponseStatus(HttpStatus.SEE_OTHER)
    @ApiResponse(responseCode = "303", description = "Open the confirmation page without changing preferences")
    @SecurityRequirements
    @Operation(operationId = "confirmEmailUnsubscribe", summary = "Open the unsubscribe confirmation page")
    public ResponseEntity<Void> confirm(@PathVariable String token) {
        return ResponseEntity.status(HttpStatus.SEE_OTHER)
                .location(URI.create(links.confirmationUrl(token)))
                .cacheControl(CacheControl.noStore())
                .header("Referrer-Policy", "no-referrer")
                .build();
    }

    @RateLimited(RateLimit.OPEN_REQUEST)
    @PostMapping(
            value = "/notifications/unsubscribe/{token}",
            consumes = {MediaType.APPLICATION_FORM_URLENCODED_VALUE, MediaType.MULTIPART_FORM_DATA_VALUE})
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponse(responseCode = "204", description = "Subscription disabled, or token no longer applicable")
    @SecurityRequirements
    @Operation(operationId = "unsubscribeEmail", summary = "Unsubscribe from one optional email subscription")
    @AuditExempt(reason = "Anonymous scoped opt-out; recording the bearer token would disclose the capability")
    public ResponseEntity<Void> unsubscribe(
            @PathVariable String token, @RequestParam("List-Unsubscribe") String action) {
        if (!"One-Click".equals(action)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "The request must be a one-click unsubscribe request.");
        }
        subscriptions.unsubscribe(token);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
