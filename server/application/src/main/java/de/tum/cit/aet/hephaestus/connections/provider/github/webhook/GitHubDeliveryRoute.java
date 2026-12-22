package de.tum.cit.aet.hephaestus.connections.provider.github.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.inbox.DeliveryRoute;
import de.tum.cit.aet.hephaestus.connections.inbox.EventSubject;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubEventType;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope.Admitted;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** A workspace receives the events of its monitored repositories and of its organization. */
@Component
public class GitHubDeliveryRoute implements DeliveryRoute {

    /** The installation that the signed payload names. The key is stored with each delivery, so it never changes. */
    public static final String INSTALLATION_ID = "Hephaestus-GitHub-Installation-Id";

    private static final Origin UNKNOWN_SOURCE = new Origin.Refused("work-event-without-source");

    private static final Set<String> INSTALLATION_EVENTS = Set.of(
            GitHubEventType.INSTALLATION.getValue(),
            GitHubEventType.INSTALLATION_REPOSITORIES.getValue(),
            GitHubEventType.INSTALLATION_TARGET.getValue());

    private final WorkspaceEventScope workspaces;

    public GitHubDeliveryRoute(WorkspaceEventScope workspaces) {
        this.workspaces = workspaces;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    /**
     * A work event can also reach a workspace that connected with a token and monitors the same repository. The
     * installation that sent it must still be active then, even when its own workspace does not monitor the repository.
     */
    @Override
    public Origin origin(String subject, Map<String, String> headers) {
        if (INSTALLATION_EVENTS.contains(subject.substring(subject.lastIndexOf('.') + 1))) {
            return new Origin.Installation(PersonSourceNamespace.GITHUB_DEFAULT_URL);
        }
        String installation = headers.get(INSTALLATION_ID);
        if (installation == null || subject.startsWith("github.?.?.")) return UNKNOWN_SOURCE;
        return new Origin.SentBy(installation, config -> isInstallation(config, installation));
    }

    /** {@link #matches} admits only this server, so no other spelling of it is stored. */
    @Override
    public String serverUrl(ConnectionConfig config) {
        return PersonSourceNamespace.GITHUB_DEFAULT_URL;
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
                .forEach(name -> subjects.add(EventSubject.repositoryFilter("github", name)));
        String login = workspace.accountLogin();
        if (login != null && !login.isBlank()) {
            subjects.add(EventSubject.organizationFilter("github", login));
        }
        return subjects;
    }

    @Override
    public boolean matches(ConnectionConfig config, WorkspaceConnectionRef connection, Map<String, String> headers) {
        boolean onGitHub = config.sourceOrigin(kind())
                .filter(PersonSourceNamespace.GITHUB_DEFAULT_URL::equals)
                .isPresent();
        return onGitHub && (config instanceof GitHubPatConfig || isInstallation(config, headers.get(INSTALLATION_ID)));
    }

    private static boolean isInstallation(ConnectionConfig config, @Nullable String installation) {
        return config instanceof GitHubAppConfig app
                && app.installationId() != null
                && app.installationId().toString().equals(installation);
    }
}
