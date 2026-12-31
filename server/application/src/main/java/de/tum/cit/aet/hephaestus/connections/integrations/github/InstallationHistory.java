package de.tum.cit.aet.hephaestus.connections.integrations.github;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Reads the installations of a closed workspace, including connections that have ended. */
@Component
@ConditionalOnServerRole
@SourceControlContract
public class InstallationHistory {
    private final StoredConnectionQuery connections;

    InstallationHistory(StoredConnectionQuery connections) {
        this.connections = connections;
    }

    /** Empty if even one installation cannot be verified with the configured App on github.com. */
    public Optional<List<Long>> ofApp(long workspaceId, long appId) {
        List<Long> ids = new ArrayList<>();
        for (var row : connections.findAll(workspaceId, IntegrationKind.GITHUB)) {
            if (!(row.config() instanceof GitHubAppConfig installation)) continue;
            Long id = installation.installationId();
            if (id == null
                    || id <= 0
                    || appId <= 0
                    || !Objects.equals(installation.appId(), appId)
                    || !ScmOrigin.same(installation.serverUrl(), PersonSourceNamespace.GITHUB_DEFAULT_URL)) {
                return Optional.empty();
            }
            ids.add(id);
        }
        return Optional.of(List.copyOf(ids));
    }
}
