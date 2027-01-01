package de.tum.cit.aet.hephaestus.accounts.signin.web;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequireOrganizationAdmin;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.web.IdentityProviderUse;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.signin.provider.LoginProviderDependents;
import de.tum.cit.aet.hephaestus.accounts.signin.provider.LoginProviderService;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.modulith.NamedInterface;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Instance-admin CRUD for {@code login_provider} rows — the sign-in options offered on the login page
 * (GitHub, GitLab.com, self-hosted GitLab). One row per SCM instance; the {@code (type, baseUrl)}
 * uniqueness is enforced at the DB layer, so a duplicate surfaces as a 409.
 *
 * <p>The client secret is write-only: it is sealed at rest and never returned. Each view carries the
 * {@code redirectUri} the admin must register on the upstream OAuth app — the single most error-prone
 * step when wiring a self-hosted GitLab.
 */
@ConditionalOnServerRole
@RestController
@RequestMapping("/admin/login-providers")
@Tag(name = "Admin")
@RequireOrganizationAdmin
public class LoginProviderAdminController {

    private final LoginProviderService loginProviderService;
    private final LoginProviderDependents dependents;

    private final AuthProperties authProperties;
    private final PublicApiUrls publicApiUrls;

    public LoginProviderAdminController(
            LoginProviderService loginProviderService,
            LoginProviderDependents dependents,
            AuthProperties authProperties,
            PublicApiUrls publicApiUrls) {
        this.loginProviderService = loginProviderService;
        this.dependents = dependents;
        this.authProperties = authProperties;
        this.publicApiUrls = publicApiUrls;
    }

    @GetMapping
    @Operation(summary = "List login providers", operationId = "adminListLoginProviders")
    public ResponseEntity<List<LoginProviderViewDTO>> list() {
        return ResponseEntity.ok(loginProviderService.listAll().stream()
                .map(p -> toView(p, authProperties.apiBaseUrl()))
                .toList());
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @PostMapping
    @Operation(summary = "Create a login provider", operationId = "adminCreateLoginProvider")
    @ApiResponse(responseCode = "201", description = "Login provider created; URL in the Location header")
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "LOGIN_PROVIDER_CREATED")
    public ResponseEntity<LoginProviderViewDTO> create(@Valid @RequestBody CreateLoginProviderRequestDTO body) {
        LoginProvider created = loginProviderService.create(body.draft());
        LoginProviderViewDTO view = toView(created, authProperties.apiBaseUrl());
        URI location = publicApiUrls.uri("/admin/login-providers/{registrationId}", created.getRegistrationId());
        return ResponseEntity.created(location).body(view);
    }

    @PatchMapping("/{registrationId}")
    @Operation(summary = "Update a login provider", operationId = "adminUpdateLoginProvider")
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "LOGIN_PROVIDER_UPDATED")
    public ResponseEntity<LoginProviderViewDTO> update(
            @PathVariable String registrationId, @Valid @RequestBody UpdateLoginProviderRequestDTO body) {
        LoginProvider updated = loginProviderService.update(
                registrationId,
                new LoginProviderService.Patch(
                        body.displayName(),
                        body.baseUrl(),
                        body.clientId(),
                        body.clientSecret(),
                        body.scopes(),
                        body.enabled(),
                        body.identifierClaim()));
        return ResponseEntity.ok(toView(updated, authProperties.apiBaseUrl()));
    }

    @DeleteMapping("/{registrationId}")
    @Operation(summary = "Delete a login provider", operationId = "adminDeleteLoginProvider")
    @ApiResponse(responseCode = "204", description = "Login provider deleted")
    @ApiResponse(
            responseCode = "503",
            description = "The login provider is deleted and its recovery record is pending (journal-pending)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "LOGIN_PROVIDER_DELETED")
    public ResponseEntity<Void> delete(@PathVariable String registrationId) {
        loginProviderService.delete(registrationId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{registrationId}/dependent-accounts")
    @Operation(
            summary = "Count the accounts that sign in only through a login provider",
            operationId = "adminCountLoginProviderDependentAccounts")
    public ResponseEntity<LoginProviderDependentAccountsDTO> countDependentAccounts(
            @PathVariable String registrationId) {
        return ResponseEntity.ok(
                new LoginProviderDependentAccountsDTO(dependents.countAccountsWithoutOtherSignIn(registrationId)));
    }

    private static LoginProviderViewDTO toView(LoginProvider p, String callbackBase) {
        return new LoginProviderViewDTO(
                p.getRegistrationId(),
                p.getType().name(),
                IdentityProviderUse.of(p.getType()),
                p.getDisplayName(),
                p.getBaseUrl(),
                p.getScopes(),
                p.getIdentifierClaim(),
                p.isEnabled(),
                p.isSeededFromEnv(),
                callbackBase + "/login/oauth2/code/" + p.getRegistrationId(),
                p.getCreatedAt(),
                p.getUpdatedAt());
    }

    /**
     * The accounts that depend on a login provider.
     *
     * @param count active accounts with no other sign-in
     */
    public record LoginProviderDependentAccountsDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long count) {}

    /** Admin view of a login provider. The client secret is never included. */
    public record LoginProviderViewDTO(
            @NonNull String registrationId,
            @NonNull String type,
            @NonNull IdentityProviderUse use,
            @NonNull String displayName,
            @NonNull String baseUrl,
            @NonNull String scopes,

            @Nullable @Schema(description = "Name of the OpenID Connect ID token claim used as the identifier")
            String identifierClaim,

            boolean enabled,
            boolean seededFromEnv,

            @NonNull @Schema(description = "Redirect/callback URI to register on the upstream OAuth app")
            String redirectUri,

            @NonNull Instant createdAt,
            @NonNull Instant updatedAt) {}

    @NamedInterface("login-providers")
    public record CreateLoginProviderRequestDTO(
            @NotBlank
            @Schema(
                    description = "Stable id used in the OAuth callback path and identity resolution",
                    example = "gitlab-acme")
            String registrationId,

            @NotNull LoginProvider.ProviderType type,

            @Nullable @Schema(description = "Label shown on the login button; defaults to the registrationId")
            String displayName,

            @Nullable
            @Schema(
                    description = "Instance base URL of a self-hosted GitLab or Outline, or the exact issuer of an"
                            + " OpenID Connect provider. GitHub and Slack have a fixed host.",
                    example = "https://gitlab.example.com")
            String baseUrl,

            @NotBlank String clientId,

            @NotBlank @Schema(description = "OAuth client secret; sealed at rest, never returned")
            String clientSecret,

            @Nullable @Schema(description = "Space-separated scopes; defaulted by provider type if omitted")
            String scopes,

            @Nullable @Schema(description = "Optional name of an OpenID Connect ID token claim", example = "uid")
            String identifierClaim) {
        public LoginProviderService.Draft draft() {
            return new LoginProviderService.Draft(
                    registrationId, type, displayName, baseUrl, clientId, clientSecret, scopes, identifierClaim);
        }

        @Override
        public String toString() {
            return "CreateLoginProviderRequestDTO[registrationId=" + registrationId + ", type=" + type
                    + ", displayName=" + displayName + ", baseUrl=" + baseUrl + ", clientId=" + clientId
                    + ", clientSecret=***, scopes=" + scopes + ", identifierClaim=" + identifierClaim + "]";
        }
    }

    public record UpdateLoginProviderRequestDTO(
            @Nullable String displayName,

            @Nullable @Schema(description = "Omit this field. The address of a saved login provider cannot change.")
            String baseUrl,

            @Nullable String clientId,

            @Nullable @Schema(description = "Omit to leave the existing secret unchanged")
            String clientSecret,

            @Nullable String scopes,
            @Nullable Boolean enabled,

            @Nullable
            @Schema(description = "OpenID Connect claim name. Omit to keep it. Send an empty string to clear it.")
            String identifierClaim) {
        @Override
        public String toString() {
            return "UpdateLoginProviderRequestDTO[displayName=" + displayName + ", baseUrl=" + baseUrl + ", clientId="
                    + clientId + ", clientSecret=***, scopes=" + scopes + ", enabled=" + enabled + ", identifierClaim="
                    + identifierClaim + "]";
        }
    }
}
