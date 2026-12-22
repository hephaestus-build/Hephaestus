package de.tum.cit.aet.hephaestus.connections.scm.github.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.consumer.ConsumerSubjectMath;
import de.tum.cit.aet.hephaestus.connections.handler.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.spi.DeliveryRoute;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope.Admitted;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;

/** A workspace receives the events of its monitored repositories and of its organization. */
@Component
public class GitHubDeliveryRoute implements DeliveryRoute {

    private final WorkspaceEventScope workspaces;

    public GitHubDeliveryRoute(WorkspaceEventScope workspaces) {
        this.workspaces = workspaces;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public Optional<List<Long>> workspaces(String subject) {
        String[] tokens = subject.split("\\.", -1);
        if (tokens.length != 4 || "?".equals(tokens[1])) {
            return Optional.of(List.of());
        }
        String owner = tokens[1].replace('~', '.');
        return Optional.of(
                "?".equals(tokens[2])
                        ? workspaces.ofAccount(owner)
                        : workspaces.monitoring(owner + "/" + tokens[2].replace('~', '.')));
    }

    @Override
    public Set<String> filters(ConnectionView connection, Admitted workspace) {
        Set<String> subjects = new HashSet<>();
        workspaces
                .monitoredRepositories(workspace.workspaceId())
                .forEach(name -> subjects.add(ConsumerSubjectMath.repositoryFilter("github", name)));
        String login = workspace.accountLogin();
        if (login != null && !login.isBlank()) {
            subjects.add(ConsumerSubjectMath.organizationFilter("github", login));
        }
        return subjects;
    }

    @Override
    public boolean matches(ConnectionConfig config, long workspaceId, Map<String, String> headers) {
        boolean onGitHub = config.sourceOrigin(kind())
                .filter(PersonSourceNamespace.GITHUB_DEFAULT_URL::equals)
                .isPresent();
        return onGitHub
                && switch (config) {
                    case ConnectionConfig.GitHubAppConfig app ->
                        app.installationId() != null
                                && app.installationId()
                                        .toString()
                                        .equals(headers.get(ProviderEvent.GITHUB_INSTALLATION_ID));
                    case ConnectionConfig.GitHubPatConfig ignored -> true;
                    default -> false;
                };
    }
}
