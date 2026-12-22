package de.tum.cit.aet.hephaestus.connections.outline.credentials;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.outline.client.OutlineAccess;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationRef;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineCredentialProvider implements ApiCredentialProvider {

    private final OutlineAccess access;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public Optional<CredentialBundle> resolve(IntegrationRef ref) {
        return access.find(ref).<CredentialBundle>flatMap(OutlineAccess.Install::bearer);
    }
}
