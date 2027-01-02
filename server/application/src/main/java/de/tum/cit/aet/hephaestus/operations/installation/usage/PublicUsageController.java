package de.tum.cit.aet.hephaestus.operations.installation.usage;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

// Anonymous by design: the instance admin chooses whether the installation publishes its three totals.
// springdoc publishes a controller's Javadoc as its API tag description.
@RestController
@ConditionalOnServerRole
@RequiredArgsConstructor
@PreAuthorize("permitAll()")
public class PublicUsageController {
    private final PublicUsageService usage;

    @RateLimited(RateLimit.PUBLIC_USAGE)
    @GetMapping(value = "/public/usage", produces = MediaType.APPLICATION_JSON_VALUE)
    @SecurityRequirements
    @Operation(operationId = "getPublicUsage", summary = "Read the totals of the Statistics page")
    public PublicUsageDTO getPublicUsage() {
        return usage.read();
    }
}
