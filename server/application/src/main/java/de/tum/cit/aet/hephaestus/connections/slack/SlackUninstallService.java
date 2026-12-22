package de.tum.cit.aet.hephaestus.connections.slack;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttention;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionCommands;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.egress.RestoreBarrierHistory;
import de.tum.cit.aet.hephaestus.connections.provider.DeliveryInbox;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailure;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.resource.IntegrationDispatchScope;
import java.io.Serial;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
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
    private final ConnectionLifecycle connectionLifecycle;
    private final ConnectionCommands connectionCommands;
    private final RestoreBarrierHistory restore;
    private final CredentialReader credentials;
    private final SlackTokenCheck tokens;
    private final ConnectionErasures erasures;
    private final IntegrationAttention attention;
    private final TransactionTemplate transactions;
    private final Clock clock;

    SlackUninstallService(
            ConnectionService connectionService,
            ConnectionLifecycle connectionLifecycle,
            ConnectionCommands connectionCommands,
            RestoreBarrierHistory restore,
            CredentialReader credentials,
            SlackTokenCheck tokens,
            ConnectionErasures erasures,
            IntegrationAttention attention,
            TransactionTemplate transactions,
            Clock clock) {
        this.connectionService = connectionService;
        this.connectionLifecycle = connectionLifecycle;
        this.connectionCommands = connectionCommands;
        this.restore = restore;
        this.credentials = credentials;
        this.tokens = tokens;
        this.erasures = erasures;
        this.attention = attention;
        this.transactions = transactions;
        this.clock = clock;
    }

    @Override
    public void onUninstall(String teamId, String eventType, String eventId) {
        // The event's inbox row names the workspace, so this checks the token and erases the data of that one only.
        long workspaceId = IntegrationDispatchScope.current()
                .flatMap(scope -> Optional.ofNullable(scope.workspaceId()))
                .orElseThrow(() -> new IllegalStateException("A Slack removal requires the workspace of its event"));
        var live = connectionService
                .findByInstanceKey(workspaceId, IntegrationKind.SLACK, teamId)
                .filter(connection -> connection.getState() == IntegrationState.ACTIVE);
        if (live.isEmpty()) {
            log.info("Slack {} for team {} — no live connection, nothing to tear down", eventType, teamId);
            return;
        }
        live.ifPresent(connection -> {
            BearerToken token = storedToken(connection)
                    .orElseThrow(() -> new IllegalStateException("No stored bot token to check with Slack"));
            if (tokens.isRevoked(teamId, token)) {
                var cause = new Cause(
                        "app_uninstalled".equalsIgnoreCase(eventType) ? "APP_UNINSTALLED" : "TOKENS_REVOKED",
                        "SLACK",
                        teamId,
                        uninstallCorrelationId(teamId, eventType, eventId),
                        "Slack " + eventType + " received");
                remove(connection, cause);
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
            if (mayPredateARestore(connection)) {
                attention.observeCredential(IntegrationKind.SLACK, workspaceId, refused.token(), true);
                return;
            }
            String teamId = connection.getInstanceKey();
            if (teamId == null || !tokens.isRevoked(teamId, refused)) return;
            var cause = new Cause(
                    "TOKENS_REVOKED",
                    "SLACK",
                    teamId,
                    // One credential ends once, so its generation names this removal.
                    "slack-token-ended-" + connection.getId() + "-" + connection.getCredentialsGeneration(),
                    "Slack refused a call because the bot token has ended");
            remove(connection, cause);
        });
    }

    /**
     * A restore can bring back a token that a later connect had replaced. Slack refuses it, but the app is still
     * installed, so its end must not erase what the restore brought back. Only a connect after the restore proves a new
     * token: a token that replaces another one leaves the time of the connect.
     */
    private boolean mayPredateARestore(Connection connection) {
        Instant connected = connection.getActivatedAt();
        return restore.lastHeldSince()
                .filter(held -> connected == null || !connected.isAfter(held))
                .isPresent();
    }

    private Optional<BearerToken> storedToken(Connection connection) {
        return credentials
                .credentialsOf(connection)
                .filter(BearerToken.class::isInstance)
                .map(BearerToken.class::cast);
    }

    private void remove(Connection connection, Cause cause) {
        // One row supplies the token and its generation, so the recheck compares the token that Slack judged.
        ConnectionGrant refused = connection.grant();
        transactions.executeWithoutResult(status -> {
            if (!DeliveryInbox.current().claim(STEP)) return;
            // Slack sends both notices for one removal, in any order. Only the one that ends the connection reports it.
            if (!connectionLifecycle.uninstallFromProvider(connection, cause, refused)) return;
            long connectionId = connection.getId();
            erasures.erase(connection.toRef());
            attention.reportEnded(connectionId, connection.getWorkspaceId());
        });
    }

    /** The notice is about an earlier installation: Slack accepts the token that the workspace uses now. */
    private void keep(Connection connection, String eventType) {
        Instant settled = clock.instant().minus(SETTLING);
        if (DeliveryInbox.current().receivedAtOr(Instant.EPOCH).isAfter(settled))
            throw new RemovalNotSettledException();
        transactions.executeWithoutResult(status -> {
            if (!DeliveryInbox.current().claim(STEP)) return;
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
