package de.tum.cit.aet.hephaestus.connections.slack;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionCommands;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionMetadataQuery;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.consumer.DeliveryInbox;
import de.tum.cit.aet.hephaestus.connections.egress.RestoreBarrierHistory;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationAttention;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailure;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.handler.IntegrationDispatchScope;
import java.io.Serial;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Handles a Slack notice that the app was removed or its bot token revoked, and a call that Slack refuses because the
 * token has ended. The notice names no installation: its time
 * is the time of dispatch, in whole seconds, and Slack does not guarantee its order. So it only starts a check. Slack's
 * answer about the stored token decides, outside a transaction, and the erasure rechecks that token under the row lock.
 */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
class SlackUninstallService implements SlackRemoval {

    private static final Logger log = LoggerFactory.getLogger(SlackUninstallService.class);

    private static final String STEP = "slack.uninstall";

    /** Slack does not say how soon its token check follows a revocation, so an accepted token counts only after this. */
    static final Duration SETTLING = Duration.ofMinutes(1);

    private final ConnectionService connectionService;
    private final ConnectionQueries queries;
    private final ConnectionCommands connectionCommands;
    private final ConnectionMetadataQuery metadata;
    private final RestoreBarrierHistory restore;
    private final CredentialReader credentials;
    private final SlackTokenCheck tokens;
    private final ConnectionStrategy connectionStrategy;
    private final IntegrationAttention attention;
    private final PrivacyJournal journal;
    private final TransactionTemplate transactions;
    private final Clock clock;

    SlackUninstallService(
            ConnectionService connectionService,
            ConnectionQueries queries,
            ConnectionCommands connectionCommands,
            ConnectionMetadataQuery metadata,
            RestoreBarrierHistory restore,
            CredentialReader credentials,
            SlackTokenCheck tokens,
            List<ConnectionStrategy> strategies,
            IntegrationAttention attention,
            PrivacyJournal journal,
            TransactionTemplate transactions,
            Clock clock) {
        this.connectionService = connectionService;
        this.queries = queries;
        this.connectionCommands = connectionCommands;
        this.metadata = metadata;
        this.restore = restore;
        this.credentials = credentials;
        this.tokens = tokens;
        var slack = strategies.stream()
                .filter(strategy -> strategy.kind() == IntegrationKind.SLACK)
                .toList();
        if (slack.size() != 1) throw new IllegalStateException("Slack requires exactly one connection strategy");
        this.connectionStrategy = slack.getFirst();
        this.attention = attention;
        this.journal = journal;
        this.transactions = transactions;
        this.clock = clock;
    }

    @Override
    public void onUninstall(String teamId, String eventType, String eventId) {
        // The event's inbox row names the workspace, so this checks the token and erases the data of that one only.
        long workspaceId = IntegrationDispatchScope.current()
                .flatMap(scope -> Optional.ofNullable(scope.workspaceId()))
                .orElseThrow(() -> new IllegalStateException("A Slack removal requires the workspace of its event"));
        var ref = new IntegrationRef(IntegrationKind.SLACK, workspaceId, teamId);
        // A suspended connection can return to ACTIVE, so it must not keep what the person granted or Slack mirrored.
        var live = connectionService
                .findReferenced(ref)
                .filter(connection -> connection.getState() == IntegrationState.ACTIVE
                        || connection.getState() == IntegrationState.SUSPENDED);
        if (live.isEmpty()) {
            log.info("Slack {} for team {} — no live connection, nothing to tear down", eventType, teamId);
            return;
        }
        live.ifPresent(connection -> {
            BearerToken token = storedToken(connection)
                    .orElseThrow(() -> new IllegalStateException("No stored bot token to check with Slack"));
            if (tokens.isRevoked(teamId, token)) {
                var request = new ConnectionService.TransitionRequest(
                        IntegrationState.UNINSTALLED,
                        "app_uninstalled".equalsIgnoreCase(eventType) ? "APP_UNINSTALLED" : "TOKENS_REVOKED",
                        "SLACK",
                        teamId,
                        uninstallCorrelationId(teamId, eventType, eventId),
                        "Slack " + eventType + " received");
                remove(ref, connection, request);
            } else {
                keep(connection, eventType);
            }
        });
    }

    @Override
    public void onEndedToken(long workspaceId, BearerToken refused) {
        var active = connectionService
                .findActive(workspaceId, IntegrationKind.SLACK)
                .filter(connection -> storedToken(connection)
                        .filter(token -> token.token().equals(refused.token()))
                        .isPresent());
        active.ifPresent(connection -> {
            if (mayPredateARestore(connection, workspaceId)) {
                attention.observeCredential(IntegrationKind.SLACK, workspaceId, refused.token(), true);
                return;
            }
            String teamId = connection.getInstanceKey();
            if (teamId == null || !tokens.isRevoked(teamId, refused)) return;
            var request = new ConnectionService.TransitionRequest(
                    IntegrationState.UNINSTALLED,
                    "TOKENS_REVOKED",
                    "SLACK",
                    teamId,
                    // One credential ends once, so its generation names this removal.
                    "slack-token-ended-" + connection.getId() + "-" + connection.getCredentialsGeneration(),
                    "Slack refused a call because the bot token has ended");
            remove(new IntegrationRef(IntegrationKind.SLACK, workspaceId, teamId), connection, request);
        });
    }

    /**
     * A restore can bring back a token that a later connect had replaced. Slack refuses it, but the app is still
     * installed, so its end must not erase what the restore brought back. Only a new authorization
     * after the restore proves a new token: an admin can also suspend and resume the connection with the restored one.
     */
    private boolean mayPredateARestore(Connection connection, long workspaceId) {
        return restore.lastHeldSince()
                .filter(held -> metadata.latestAuthorization(workspaceId, connection.getId())
                        .filter(connected -> connected.isAfter(held))
                        .isEmpty())
                .isPresent();
    }

    private Optional<BearerToken> storedToken(Connection connection) {
        return credentials
                .credentialsOf(connection)
                .filter(BearerToken.class::isInstance)
                .map(BearerToken.class::cast);
    }

    private void remove(IntegrationRef ref, Connection connection, ConnectionService.TransitionRequest request) {
        // The row that supplied the token also supplies its generation, so the recheck compares the token that Slack
        // judged.
        var refused = new ConnectionService.CredentialFence(
                connection.getId(), connection.getCredentialsGeneration(), connection.getLifecycleGeneration());
        transactions.executeWithoutResult(status -> {
            if (!DeliveryInbox.claim(STEP)) return;
            // Slack sends both notices for one removal, in any order. Only the one that ends the connection reports it.
            connectionService
                    .uninstallFromProvider(connection, request, refused)
                    .ifPresent(ended -> {
                        long connectionId = ended.getId();
                        requireUnambiguousErasure(ref.workspaceId(), connectionId);
                        connectionStrategy.eraseLocalData(ref);
                        ConnectionErasures.record(journal, connectionId, ref.workspaceId());
                        attention.reportEnded(connectionId, ref.workspaceId());
                    });
        });
    }

    /** The eraser cannot distinguish two installations in one workspace. Let the inbox retry the whole transaction. */
    private void requireUnambiguousErasure(long workspaceId, long connectionId) {
        boolean shared = queries.findByWorkspaceId(workspaceId).stream()
                .anyMatch(view -> view.kind() == IntegrationKind.SLACK
                        && view.id() != connectionId
                        && (view.state() == IntegrationState.ACTIVE || view.state() == IntegrationState.SUSPENDED));
        if (shared) throw new IllegalStateException("Cannot erase a workspace with multiple live Slack connections");
    }

    /** The notice is about an earlier installation: Slack accepts the token that the workspace uses now. */
    private void keep(Connection connection, String eventType) {
        Instant settled = clock.instant().minus(SETTLING);
        if (DeliveryInbox.receivedAtOr(Instant.EPOCH).isAfter(settled)) throw new RemovalNotSettledException();
        transactions.executeWithoutResult(status -> {
            if (!DeliveryInbox.claim(STEP)) return;
            connectionCommands.recordSystemEvent(
                    connection, "REMOVAL_NOT_CONFIRMED", "Slack still accepts the bot token after " + eventType);
        });
        log.info("Slack {} kept connection {}: Slack still accepts its bot token", eventType, connection.getId());
    }

    private static String uninstallCorrelationId(String teamId, String eventType, String eventId) {
        String stableEventId = eventId == null || eventId.isBlank() ? teamId : eventId;
        return "slack-" + eventType + "-" + stableEventId;
    }

    /** The inbox tries the notice again later. */
    static final class RemovalNotSettledException extends RuntimeException implements TransientFailure {

        @Serial
        private static final long serialVersionUID = 1L;

        RemovalNotSettledException() {
            super("Slack still accepts the bot token shortly after its removal notice");
        }
    }
}
