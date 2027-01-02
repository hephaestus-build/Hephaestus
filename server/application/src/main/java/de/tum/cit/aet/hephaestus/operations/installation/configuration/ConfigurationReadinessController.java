package de.tum.cit.aet.hephaestus.operations.installation.configuration;

import de.tum.cit.aet.hephaestus.accounts.account.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderCatalog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@ConditionalOnServerRole
@RestController
@RequestMapping("/admin/configuration-readiness")
@Tag(name = "Configuration Readiness", description = "Redacted production configuration facts")
@RequireInstanceAdmin
public class ConfigurationReadinessController {

    private final ConfigurationReadinessEvaluator evaluator;
    private final IdentityProviderCatalog identityProviderCatalog;
    private final OrganizationJobs organizations;

    ConfigurationReadinessController(
            ConfigurationReadinessEvaluator evaluator,
            IdentityProviderCatalog identityProviderCatalog,
            OrganizationJobs organizations) {
        this.organizations = organizations;
        this.evaluator = evaluator;
        this.identityProviderCatalog = identityProviderCatalog;
    }

    @GetMapping
    @Operation(summary = "Get redacted configuration readiness", operationId = "adminGetConfigurationReadiness")
    public List<ConfigurationFactDTO> get() {
        // Each organization has its own sign-in providers.
        return evaluator.evaluateReadiness(!organizations
                .inActiveOrganizations(identityProviderCatalog::hasEnabledPrimarySignInProvider)
                .contains(false));
    }
}
