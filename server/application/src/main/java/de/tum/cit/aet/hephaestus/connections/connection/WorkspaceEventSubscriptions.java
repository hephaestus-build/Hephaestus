package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.consumer.ConsumerSubjectMath;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.spi.ProviderEventSubscriptions;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope.Admitted;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * A workspace receives the deliveries that its subscription matches: GitHub events of its monitored repositories and of
 * its organization, every event of its GitLab connection's hook, and the events of its Slack team and its Outline
 * subscription. A workspace outside the instance's scope filter receives none, and a paused one receives only a notice
 * that ends one of its connections.
 */
@Component
public class WorkspaceEventSubscriptions implements ProviderEventSubscriptions {

    private final WorkspaceEventScope workspaces;
    private final ConnectionQueries connections;
    private final boolean outlineEnabled;
    private final boolean slackEnabled;
    private final boolean gitlabEnabled;

    public WorkspaceEventSubscriptions(
            WorkspaceEventScope workspaces,
            ConnectionQueries connections,
            @Value("${hephaestus.integration.outline.enabled:false}") boolean outlineEnabled,
            @Value("${hephaestus.integration.slack.enabled:false}") boolean slackEnabled,
            @Value("${hephaestus.integration.gitlab.enabled:false}") boolean gitlabEnabled) {
        this.workspaces = workspaces;
        this.connections = connections;
        this.outlineEnabled = outlineEnabled;
        this.slackEnabled = slackEnabled;
        this.gitlabEnabled = gitlabEnabled;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Subscription> subscribers(String subject) {
        Optional<IntegrationKind> kind = ConsumerSubjectMath.kindFromSubjectPrefix(subject);
        if (kind.isEmpty() || !enabled(kind.get())) return List.of();
        return candidates(kind.get(), subject).stream()
                .distinct()
                .sorted()
                .flatMap(workspaceId -> admitted(workspaceId, subject).stream()
                        .flatMap(workspace -> connections.findByWorkspaceId(workspaceId).stream()
                                .filter(connection -> connection.kind() == kind.get())
                                .filter(connection -> filters(workspace, connection).stream()
                                        .anyMatch(filter -> ConsumerSubjectMath.matchesFilter(filter, subject)))
                                .sorted(Comparator.comparingLong(ConnectionView::id))
                                .map(connection -> new Subscription(workspaceId, connection.id()))))
                .toList();
    }

    private Optional<Admitted> admitted(long workspaceId, String subject) {
        return ConsumerSubjectMath.isRemovalNotice(subject)
                ? workspaces.admittedForRemoval(workspaceId)
                : workspaces.admitted(workspaceId);
    }

    private boolean enabled(IntegrationKind kind) {
        return switch (kind) {
            case GITHUB -> true;
            case GITLAB -> gitlabEnabled;
            case SLACK -> slackEnabled;
            case OUTLINE -> outlineEnabled;
            case FIGMA -> false;
        };
    }

    /** The workspaces that may subscribe to {@code subject}: few, so each one's full filter check stays cheap. */
    private List<Long> candidates(IntegrationKind kind, String subject) {
        if (kind != IntegrationKind.GITHUB) {
            return Arrays.stream(IntegrationState.values())
                    .flatMap(state -> connections.findWorkspaceIdsByKindAndState(kind, state).stream())
                    .toList();
        }
        String[] tokens = subject.split("\\.", -1);
        if (tokens.length != 4 || "?".equals(tokens[1])) {
            return List.of();
        }
        String owner = tokens[1].replace('~', '.');
        if ("?".equals(tokens[2])) {
            return workspaces.ofAccount(owner);
        }
        return workspaces.monitoring(owner + "/" + tokens[2].replace('~', '.'));
    }

    /** Route membership and lifecycle admission are separate: the receiver locks and checks the latter. */
    private Set<String> filters(Admitted workspace, ConnectionView connection) {
        Set<String> subjects = new HashSet<>();
        switch (connection.kind()) {
            case FIGMA -> {
                return Set.of();
            }
            case GITHUB -> {
                workspaces
                        .monitoredRepositories(workspace.workspaceId())
                        .forEach(name -> subjects.add(ConsumerSubjectMath.repositoryFilter("github", name)));
                String login = workspace.accountLogin();
                if (login != null && !login.isBlank()) {
                    subjects.add(ConsumerSubjectMath.organizationFilter("github", login));
                }
            }
            case GITLAB -> subjects.add(ConsumerSubjectMath.connectionFilter("gitlab", connection.id()));
            case SLACK -> {
                if (connection.config() instanceof ConnectionConfig.SlackConfig config
                        && config.teamId() != null
                        && !config.teamId().isBlank()) {
                    subjects.add(ConsumerSubjectMath.teamFilter("slack", config.teamId()));
                }
            }
            case OUTLINE -> {
                if (connection.config() instanceof ConnectionConfig.OutlineConfig config
                        && config.webhookSubscriptionId() != null
                        && !config.webhookSubscriptionId().isBlank()) {
                    subjects.add(ConsumerSubjectMath.subscriptionFilter("outline", config.webhookSubscriptionId()));
                }
            }
        }
        return subjects;
    }
}
