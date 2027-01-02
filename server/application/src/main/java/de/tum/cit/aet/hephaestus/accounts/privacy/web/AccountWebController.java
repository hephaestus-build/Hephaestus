package de.tum.cit.aet.hephaestus.accounts.privacy.web;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identities.web.IdentityProviderUse;
import de.tum.cit.aet.hephaestus.accounts.privacy.AccountDeletionAdmission;
import de.tum.cit.aet.hephaestus.accounts.privacy.consent.ConsentService;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.AccountService;
import de.tum.cit.aet.hephaestus.accounts.signin.oauth.AuthIntentCookie;
import de.tum.cit.aet.hephaestus.accounts.signin.webauthn.PasskeyAssurancePolicy;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@ConditionalOnServerRole
@RestController
@RequestMapping("/user")
@Tag(name = "Account")
@PreAuthorize("isAuthenticated()")
public class AccountWebController {

    private final AccountService accountService;
    private final ConsentService consentService;
    private final PasskeyAssurancePolicy passkeys;
    private final AccountDeletionAdmission erasure;
    private final IdentityProviderLookup providers;

    public AccountWebController(
            AccountService accountService,
            ConsentService consentService,
            PasskeyAssurancePolicy passkeys,
            AccountDeletionAdmission erasure,
            IdentityProviderLookup providers) {
        this.providers = providers;
        this.accountService = accountService;
        this.consentService = consentService;
        this.passkeys = passkeys;
        this.erasure = erasure;
    }

    public record CurrentUserViewDTO(
            Long id,
            String displayName,
            @Nullable String primaryEmail,
            String appRole,
            String status,
            // Identity fields the SPA's useAuth() surface needs (sourced from the primary
            // Identity).
            @Nullable String username,
            @Nullable String avatarUrl,
            @Nullable String profileUrl,
            @Nullable String identityProvider,
            @Nullable String gitProviderId,
            // Every SCM instance the user has an active identity on, so the workspace-creation
            // wizard can
            // gate on the *target instance* rather than merely "has any GitLab identity".
            List<LinkedProviderDTO> linkedProviders,
            List<String> roles,
            // Access-token expiry (epoch seconds) so the SPA can schedule a proactive refresh
            // before it
            // lapses, rather than waiting for a 401 (BFF pattern; see
            // CurrentAccount.accessTokenExpiresAt).
            @Nullable Long accessTokenExpiresAt,

            @Schema(
                    description =
                            "The account's consent, so that a client decides the consent gate before it sends a read the gate refuses",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            ConsentService.ConsentStatusDTO consent,

            @Nullable Boolean organizationSuspended) {}

    /** A provider instance the current user is linked to: its type and server-url origin, or an OIDC provider's issuer. */
    public record LinkedProviderDTO(
            long serverId, String type, @Nullable String serverUrl) {}

    public record IdentityViewDTO(
            @NonNull Long id,
            long serverId,
            @NonNull String providerType,
            @Nullable IdentityProviderUse use,

            @Schema(
                    description =
                            "False while no other connected account can sign this person in. An account that is only linked can always be disconnected",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            boolean canDisconnect,

            @NonNull String subject,
            @Nullable String username,
            @Nullable String displayName,
            @Nullable String avatarUrl,
            @Nullable Instant lastLoginAt,
            @Nullable Instant linkedAt,
            @Nullable String linkConfirmation,
            @NonNull ProviderReference reference) {}

    @GetMapping
    @Operation(summary = "Get the current user", operationId = "getCurrentUser")
    public ResponseEntity<CurrentUserViewDTO> currentUser() {
        Account account = accountService.requireById(CurrentAccount.requireId());
        var identities = accountService.activeIdentities(Objects.requireNonNull(account.getId()));
        // Primary identity = most recently used active link (login source for the SPA).
        Identity primary = identities.stream().findFirst().orElse(null);
        var profile = primary == null
                ? null
                : accountService.identityProfiles(List.of(primary)).get(primary);
        var instances = instances(identities);
        List<LinkedProviderDTO> linkedProviders = identities.stream()
                .map(identity -> Objects.requireNonNull(instances.get(identity.getServerId())))
                .filter(provider -> !provider.workspaceOnly())
                .map(provider -> new LinkedProviderDTO(
                        provider.id(),
                        provider.type().name(),
                        provider.address().orElse(null)))
                .distinct()
                .toList();
        return ResponseEntity.ok(new CurrentUserViewDTO(
                Objects.requireNonNull(account.getId()),
                account.getDisplayName(),
                account.getPrimaryEmail(),
                account.getAppRole().name(),
                account.getStatus().name(),
                profile != null ? profile.login() : null,
                profile != null ? profile.avatarUrl() : null,
                profile != null ? profile.profileUrl() : null,
                primary != null
                        ? Objects.requireNonNull(instances.get(primary.getServerId()))
                                .type()
                                .name()
                        : null,
                primary != null ? primary.getProviderUserKey() : null,
                linkedProviders,
                CurrentAccount.roles(),
                CurrentAccount.accessTokenExpiresAt(),
                consentService.status(Objects.requireNonNull(account.getId())),
                OrganizationContext.privacyOnly() ? Boolean.TRUE : null));
    }

    @GetMapping("/identities")
    @Operation(summary = "List linked identity providers", operationId = "listLinkedIdentities")
    public ResponseEntity<List<IdentityViewDTO>> identities(HttpServletRequest request, HttpServletResponse response) {
        long accountId = CurrentAccount.requireId();
        var identities = accountService.activeIdentities(accountId);
        var profiles = accountService.identityProfiles(identities);
        var disconnectable = accountService.disconnectableIdentities(identities);
        var confirmation = accountService.takeLinkConfirmation(request, response, accountId);
        var instances = instances(identities);
        var names = accountService.oidcProviderNames(instances.values().stream()
                .filter(provider -> provider.type() == IdentityProviderType.OIDC)
                .map(provider -> provider.id())
                .toList());
        List<IdentityViewDTO> views = identities.stream()
                .map(identity -> toView(
                        identity,
                        profiles.get(identity),
                        disconnectable.contains(identity.getId()),
                        confirmation,
                        Objects.requireNonNull(instances.get(identity.getServerId())),
                        names))
                .toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(views);
    }

    // A stolen session alone must not remove a way to sign in: that is a lockout, or the first step of a takeover.
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "IDENTITY_UNLINKED")
    @RequiresRecentSignIn
    @DeleteMapping("/identities/{id}")
    @Operation(summary = "Unlink one of the current user's linked identity providers", operationId = "unlinkIdentity")
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "Identity unlinked"),
        @ApiResponse(
                responseCode = "403",
                description = "The caller has not signed in recently (problem type step-up-required)",
                content = @Content(schema = @Schema(implementation = ProblemDetail.class))),
        @ApiResponse(responseCode = "404", description = "No such identity on the current account"),
        @ApiResponse(responseCode = "409", description = "No other connected account can sign this person in"),
    })
    public ResponseEntity<Void> unlinkIdentity(@PathVariable Long id) {
        passkeys.requirePersonal(SecurityContextHolder.getContext().getAuthentication());
        accountService.unlinkIdentity(CurrentAccount.requireId(), id);
        return ResponseEntity.noContent().build();
    }

    @RateLimited(RateLimit.DELETE_USER)
    @DeleteMapping
    @Operation(summary = "Delete the current account (GDPR Art. 17)", operationId = "deleteCurrentUser")
    @ApiResponse(
            responseCode = "202",
            description = "Account erasure accepted and the account is on hold. An instance admin must finish it",
            content = @Content(schema = @Schema(implementation = AccountDeletionDTO.class)))
    @ApiResponse(responseCode = "200", description = "Account erasure accepted and the account is on hold")
    @ApiResponse(
            responseCode = "409",
            description =
                    "The server refused the deletion, and the account did not change. The detail gives the reason",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The account is on hold and its journal copy is pending (journal-pending)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "403",
            description = "The caller has not signed in recently (problem type step-up-required)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "ACCOUNT_DELETED")
    @RequiresRecentSignIn
    public ResponseEntity<AccountDeletionDTO> deleteAccount(
            @RequestHeader(value = "X-Confirm-Delete", required = false) @Nullable String confirmHeader) {
        Long accountId = CurrentAccount.requireId();
        if (confirmHeader == null || !confirmHeader.equals(String.valueOf(accountId))) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "To confirm deletion, set the X-Confirm-Delete header to your account ID.");
        }
        var accepted = erasure.requestDeletion(accountId);
        var status = switch (accepted.finish()) {
            case HEPHAESTUS -> HttpStatus.OK;
            case INSTANCE_ADMIN -> HttpStatus.ACCEPTED;
        };
        return ResponseEntity.status(status)
                .body(new AccountDeletionDTO(accepted.reference(), accepted.emailFollows()));
    }

    @Schema(name = "AccountDeletion")
    public record AccountDeletionDTO(
            @NonNull @Schema(description = "Names this request to the privacy contact. It is random and opens nothing")
            UUID reference,

            @Schema(
                    requiredMode = RequiredMode.REQUIRED,
                    description = "Whether the person gets an email when the erasure is complete")
            boolean emailFollows) {}

    private Map<Long, IdentityProviderLookup.Provider> instances(List<Identity> identities) {
        return providers.requireByIds(
                identities.stream().map(Identity::getServerId).collect(Collectors.toSet()));
    }

    private static IdentityViewDTO toView(
            Identity il,
            GitProviderRegistry.@Nullable IdentityProfile profile,
            boolean canDisconnect,
            AuthIntentCookie.@Nullable Confirmation confirmation,
            IdentityProviderLookup.Provider provider,
            Map<Long, String> issuerNames) {
        String providerType = provider.type().name();
        String displayName = profile != null
                ? profile.displayName()
                : provider.type() == IdentityProviderType.OIDC ? issuerNames.get(provider.id()) : null;
        return new IdentityViewDTO(
                il.getId(),
                provider.id(),
                providerType,
                IdentityProviderUse.forIdentity(provider),
                canDisconnect,
                il.getProviderUserKey(),
                profile == null ? null : profile.login(),
                displayName,
                profile == null ? null : profile.avatarUrl(),
                il.getLastLoginAt(),
                il.getLinkedAt(),
                confirmation == null ? null : confirmation.forIdentity(il.getId()),
                identityReference(il, provider, profile, displayName));
    }

    private static ProviderReference identityReference(
            Identity identity,
            IdentityProviderLookup.Provider provider,
            GitProviderRegistry.@Nullable IdentityProfile profile,
            @Nullable String displayName) {
        var type = provider.type();
        var address = provider.address().orElse(null);
        if (address == null) return ProviderReference.UNAVAILABLE;
        var key = "identity:" + provider.id();
        var id = Long.toString(identity.getId());
        if (provider.type() == IdentityProviderType.OIDC) {
            var name = Objects.requireNonNullElse(displayName, type.displayName());
            var host = ScmOrigin.of(address)
                    .map(url -> URI.create(url).getRawAuthority())
                    .orElse(null);
            return new ProviderReference.Origin(key, provider.type().name(), name, host).person(id, null, name, null);
        }
        var origin = ProviderReference.Origin.of(key, type, address);
        return origin.person(
                id,
                profile == null ? null : profile.login(),
                profile == null ? type.displayName() : profile.displayName(),
                profile == null ? null : profile.avatarUrl());
    }
}
