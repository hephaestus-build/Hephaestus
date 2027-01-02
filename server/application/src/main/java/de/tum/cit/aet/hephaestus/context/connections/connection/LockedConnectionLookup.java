package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectableTool;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Installation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Sender;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Subscription;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Team;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Webhook;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Work;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceEventScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceEventScope.Admitted;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Finds the connections that the sender of an event names, locks them, and compares them with the sender again. A
 * workspace outside the instance's scope filter receives nothing. A paused one receives only an event that only removes,
 * and the click of a person on a button that Hephaestus sent.
 *
 * <p>The candidates are read before the locks, also those that are not active, so that each refusal has a reason.
 */
@Component
@RequiredArgsConstructor
class LockedConnectionLookup implements ConnectionLookup {

    private final WorkspaceEventScope workspaces;
    private final ConnectedRepositories repositories;
    private final ConnectionRepository connections;
    private final ConnectionWebhooks webhooks;
    private final List<ConnectableTool> tools;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    /** A connection, in any state, that may receive the event. */
    private record Candidate(long workspaceId, long connectionId) {}

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Recipients recipients(IntegrationKind kind, VerifiedEvent event) {
        if (tools.stream().noneMatch(tool -> tool.kind().equals(kind) && tool.turnedOn()))
            return refused("no-subscription");
        return switch (event.sender()) {
            case null -> refused("work-event-without-source");
            case Sender sender -> compared(kind, sender, event.whilePaused());
        };
    }

    private Recipients compared(IntegrationKind kind, Sender sender, boolean whilePaused) {
        var refusals = new ArrayList<String>();
        var admitted = candidates(kind, sender, whilePaused).stream()
                .filter(candidate -> admitted(candidate.workspaceId(), whilePaused))
                .sorted(Comparator.comparingLong(Candidate::workspaceId).thenComparingLong(Candidate::connectionId))
                .toList();
        var candidates = stillFollowing(admitted, sender);
        if (candidates.isEmpty()) refusals.add("no-subscription");
        // An installation can send an event for other connections only while its own connection is active.
        var senders = sender instanceof Installation installation
                ? withProviderAccount(kind, installation.id())
                : List.<Candidate>of();
        var locked = lock(Stream.concat(candidates.stream(), senders.stream()));
        if (sender instanceof Installation installation
                && senders.stream()
                        .map(source -> locked.get(source.connectionId()))
                        .noneMatch(source -> source != null
                                && active(source, kind)
                                && isInstallation(source.getConfig(), installation))) {
            refusals.add("connection-not-active");
            return new Recipients(List.of(), refusals);
        }
        var active = new ArrayList<Recipient>();
        for (var candidate : candidates) {
            Connection connection = locked.get(candidate.connectionId());
            if (connection == null) {
                refusals.add("connection-missing");
            } else if (!active(connection, kind)) {
                refusals.add("connection-not-active");
            } else if (connection.getServerId() == null || !matches(connection, sender)) {
                refusals.add("connection-route-mismatch");
            } else {
                active.add(new Recipient(
                        candidate.workspaceId(),
                        candidate.connectionId(),
                        serverUrl(connection, sender),
                        Objects.requireNonNull(connection.getServerId()),
                        connection.getLifecycleGeneration()));
            }
        }
        return new Recipients(active, refusals);
    }

    private static Recipients refused(String reason) {
        return new Recipients(List.of(), List.of(reason));
    }

    private List<Candidate> candidates(IntegrationKind kind, Sender sender, boolean whilePaused) {
        return switch (sender) {
            case Webhook webhook -> List.of(new Candidate(webhook.workspaceId(), webhook.connectionId()));
            case Subscription subscription ->
                webhooks.holders(WebhookSet.Target.SUBSCRIPTION, subscription.nativeId()).stream()
                        .filter(holder -> subscription.route().equals(holder.route()))
                        .map(holder -> new Candidate(holder.workspaceId(), holder.connectionId()))
                        .toList();
            case Team team -> withProviderAccount(kind, team.id());
            case Installation installation ->
                installation.work() == null
                        ? withProviderAccount(kind, installation.id())
                        : reading(kind, installation.work(), whilePaused);
        };
    }

    /** The connections of the workspaces that monitor the repository, or that belong to the account. */
    private List<Candidate> reading(IntegrationKind kind, Work work, boolean whilePaused) {
        var named = work.repository() == null ? ofAccount(work.owner(), whilePaused) : following(work);
        return named.stream()
                .distinct()
                .flatMap(workspaceId -> connections.findViewsByWorkspaceId(workspaceId).stream()
                        .filter(connection -> connection.kind().equals(kind))
                        .map(connection -> new Candidate(workspaceId, connection.id())))
                .toList();
    }

    /**
     * Asks a second time which workspaces follow the repository. The first answer is older than the state of the
     * workspace: in between, a paused workspace can lose the repository and then resume.
     */
    private List<Candidate> stillFollowing(List<Candidate> admitted, Sender sender) {
        var work = sender instanceof Installation installation ? installation.work() : null;
        if (admitted.isEmpty() || work == null || work.repository() == null) return admitted;
        var following = following(work);
        return admitted.stream()
                .filter(candidate -> following.contains(candidate.workspaceId()))
                .toList();
    }

    private List<Long> following(Work work) {
        return repositories.workspacesFollowing(work.owner() + "/" + work.repository());
    }

    private List<Long> ofAccount(String login, boolean whilePaused) {
        return workspaces.ofAccount(login).stream()
                .filter(workspaceId -> standing(workspaceId, whilePaused)
                        .map(Admitted::accountLogin)
                        .filter(login::equals)
                        .isPresent())
                .toList();
    }

    private List<Candidate> withProviderAccount(IntegrationKind kind, String providerAccountId) {
        return connections
                .findAllByKindAndProviderAccountIdAndStateIn(
                        kind, providerAccountId, Arrays.asList(ConnectionState.values()))
                .stream()
                .map(connection ->
                        new Candidate(connection.getWorkspaceId(), Objects.requireNonNull(connection.getId())))
                .toList();
    }

    private boolean admitted(long workspaceId, boolean whilePaused) {
        return standing(workspaceId, whilePaused).isPresent();
    }

    private Optional<Admitted> standing(long workspaceId, boolean whilePaused) {
        return whilePaused ? workspaces.admittedWhilePaused(workspaceId) : workspaces.admitted(workspaceId);
    }

    /** The connections that still exist, by id. The order of the ids is one order for all workspaces. */
    private Map<Long, Connection> lock(Stream<Candidate> candidates) {
        var ordered = new TreeMap<Long, Long>();
        candidates.forEach(candidate -> ordered.put(candidate.connectionId(), candidate.workspaceId()));
        var locked = new TreeMap<Long, Connection>();
        ordered.forEach((id, workspaceId) -> connections
                .findAndLockLifecycleConnection(id, workspaceId)
                .flatMap(held -> connections.findByIdAndWorkspaceId(held, workspaceId))
                .ifPresent(connection -> {
                    // The selection may have loaded this entity before a concurrent disconnect committed.
                    Objects.requireNonNull(entityManager).refresh(connection);
                    locked.put(id, connection);
                }));
        return locked;
    }

    private static boolean active(Connection connection, IntegrationKind kind) {
        return connection.getKind().equals(kind) && connection.getState() == ConnectionState.ACTIVE;
    }

    /** Whether the locked connection is the one that the sender names, and still holds the webhook that sent the event. */
    private boolean matches(Connection connection, Sender sender) {
        long workspaceId = connection.getWorkspaceId();
        long id = Objects.requireNonNull(connection.getId());
        ConnectionConfig config = connection.getConfig();
        return switch (sender) {
            case Webhook webhook ->
                isOn(connection, webhook.serverUrl())
                        && Objects.equals(config.connectedGroupId(), webhook.groupId())
                        && webhooks.admits(
                                workspaceId, id, webhook.registration(), webhook.hook(), webhook.projectId());
            case Subscription subscription ->
                webhooks.find(workspaceId, id).admits(subscription.nativeId(), subscription.route());
            case Team team ->
                team.id().equals(connection.getProviderAccountId())
                        && Objects.equals(team.appId(), connection.getAppId());
            case Installation installation ->
                isOn(connection, installation.serverUrl())
                        && (isInstallation(config, installation)
                                || (installation.work() != null && readsWithAToken(config)));
        };
    }

    private static boolean isOn(Connection connection, String serverUrl) {
        return connection
                .getConfig()
                .sourceServer(connection.getKind())
                .filter(server -> server.matches(serverUrl))
                .isPresent();
    }

    private static boolean isInstallation(ConnectionConfig config, Installation installation) {
        return config.usesInstallation(installation.appId(), installation.id());
    }

    /** A connection with a token has no installation, so every installation that reads the same work sends it events. */
    private static boolean readsWithAToken(ConnectionConfig config) {
        return config.sourceAccess()
                .filter(access -> access.mode() == AuthMode.ACCESS_TOKEN)
                .isPresent();
    }

    private static String serverUrl(Connection connection, Sender sender) {
        return switch (sender) {
            case Team team -> team.serverUrl();
            case Installation installation -> installation.serverUrl();
            case Webhook ignored -> serverUrl(connection);
            case Subscription ignored -> serverUrl(connection);
        };
    }

    private static String serverUrl(Connection connection) {
        return connection
                .getConfig()
                .sourceServer(connection.getKind())
                .orElseThrow(() -> new IllegalStateException("An active connection requires its server"))
                .value();
    }
}
