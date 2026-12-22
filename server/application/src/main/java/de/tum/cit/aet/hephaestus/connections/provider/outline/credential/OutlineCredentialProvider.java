package de.tum.cit.aet.hephaestus.connections.provider.outline.credential;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.access.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.provider.ApiCredentialProvider;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess;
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
    public Optional<CredentialBundle> resolve(WorkspaceConnectionRef ref) {
        return access.find(ref).<CredentialBundle>flatMap(OutlineAccess.Install::bearer);
    }
}
