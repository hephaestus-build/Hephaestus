package de.tum.cit.aet.hephaestus.operations.scm.github.productfeedback;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.operations.productfeedback.DestinationSettings;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRepositoryExclusion;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The configured private repository holds reports for its maintainers, so it stays out of every workspace. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PrivateRepositoryExclusion implements WorkspaceRepositoryExclusion {
    private final DestinationSettings settings;

    @Override
    public Optional<ExcludedRepository> current() {
        return settings.privateRepository()
                .map(repository -> new ExcludedRepository(
                        IntegrationKind.GITHUB,
                        PersonSourceNamespace.GITHUB_DEFAULT_URL,
                        repository.nameWithOwner(),
                        repository.nativeId()));
    }
}
