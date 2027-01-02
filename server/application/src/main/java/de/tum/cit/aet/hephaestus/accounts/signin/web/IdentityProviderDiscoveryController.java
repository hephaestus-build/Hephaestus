package de.tum.cit.aet.hephaestus.accounts.signin.web;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderCatalog;
import de.tum.cit.aet.hephaestus.accounts.identities.web.IdentityProviderUse;
import de.tum.cit.aet.hephaestus.accounts.signin.dev.DevLoginService;
import de.tum.cit.aet.hephaestus.accounts.signin.provider.LoginProviderService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public discovery of registered providers and the optional development sign-in form. */
@ConditionalOnServerRole
@RestController
@Tag(name = "Auth discovery")
public class IdentityProviderDiscoveryController {

    /** Synthetic registration id + provider type for the optional passwordless dev sign-in row. */
    private static final String DEV_REGISTRATION_ID = "dev";

    private static final String DEV_PROVIDER_TYPE = "DEV";

    private final IdentityProviderCatalog identityProviderCatalog;
    private final LoginProviderService loginProviderService;
    private final DevLoginService devLoginService;

    public IdentityProviderDiscoveryController(
            IdentityProviderCatalog identityProviderCatalog,
            LoginProviderService loginProviderService,
            DevLoginService devLoginService) {
        this.identityProviderCatalog = identityProviderCatalog;
        this.loginProviderService = loginProviderService;
        this.devLoginService = devLoginService;
    }

    /** The server ID identifies a registration's server. The URL is the OAuth origin, or the exact OIDC issuer. */
    public record IdentityProviderViewDTO(
            String registrationId,
            @Nullable Long serverId,
            String displayName,
            String providerType,
            String baseUrl,
            @NonNull IdentityProviderUse use) {}

    @RateLimited(RateLimit.OPEN_REQUEST)
    @GetMapping("/identity-providers")
    @PreAuthorize("permitAll()")
    @Operation(summary = "List available identity providers", operationId = "listIdentityProviders")
    public ResponseEntity<List<IdentityProviderViewDTO>> list() {
        Map<String, LoginProvider> byRegistrationId = loginProviderService.listEnabled().stream()
                .collect(Collectors.toMap(LoginProvider::getRegistrationId, provider -> provider));
        List<IdentityProviderViewDTO> views = new ArrayList<>();
        for (ClientRegistration reg : identityProviderCatalog.listRegistrations()) {
            // The provider type drives the SPA's icon choice and link-only filtering, so it comes from
            // the configured provider only. Both lists read the enabled login_provider rows; a row
            // enabled between the two reads has no type yet and appears on the next request.
            var provider = byRegistrationId.get(reg.getRegistrationId());
            if (provider == null) {
                continue;
            }
            var type = provider.getType();
            views.add(new IdentityProviderViewDTO(
                    reg.getRegistrationId(),
                    provider.getServerId(),
                    reg.getClientName() != null ? reg.getClientName() : reg.getRegistrationId(),
                    type.name(),
                    type == LoginProvider.ProviderType.OIDC ? issuerOf(reg) : baseUrlOf(reg),
                    IdentityProviderUse.of(type)));
        }
        if (devLoginService.isEnabled()) {
            views.add(new IdentityProviderViewDTO(
                    DEV_REGISTRATION_ID, null, "Dev sign-in", DEV_PROVIDER_TYPE, "", IdentityProviderUse.DEV_SIGN_IN));
        }
        return ResponseEntity.ok(views);
    }

    /** An OIDC provider is its issuer, path included, as the account's linked identity reports it. */
    static String issuerOf(ClientRegistration reg) {
        return ServerAddress.lookup("OIDC", reg.getProviderDetails().getIssuerUri())
                .map(ServerAddress::value)
                .orElse("");
    }

    /** The {@link ScmOrigin} of the authorization endpoint, so clients compare instances as plain strings. */
    static String baseUrlOf(ClientRegistration reg) {
        return ScmOrigin.of(reg.getProviderDetails().getAuthorizationUri()).orElse("");
    }
}
