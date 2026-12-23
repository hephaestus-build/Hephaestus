package de.tum.cit.aet.hephaestus.connections.provider.slack.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionChangeLogWriter;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.connection.RestoreBarrierHistory;
import de.tum.cit.aet.hephaestus.connections.inbox.DeliveryInbox;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.slack.credential.SlackTokenEndedEvent;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailure;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.resource.IntegrationDispatchScope;
import java.io.Serial;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Handles a Slack notice that the app was removed or its bot token revoked, and a call that Slack refuses because the
 * token has ended. The notice names no installation: its time
 * is the time of dispatch, in whole seconds, and Slack does not guarantee its order. So it only starts a check. Slack's
 * answer about the stored token decides, outside a transaction, and the removal rechecks that token under the row lock.
 *
 * <p>The removal closes access and deletes the token at once. The data stays for {@link #KEEP_DATA}, so a verified
 * reconnect of the same Slack workspace in that time loses nothing (ADR 0123).
 */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackBotTokenRevocationService {

    private static final Logger log = LoggerFactory.getLogger(SlackBotTokenRevocationService.class);

    private static final String STEP = "slack.uninstall";

    /**
     * Slack does not say how soon its token check follows a revocation, so after a notice an accepted token counts only
     * when this time has passed.
     */
    static final Duration SETTLING = Duration.ofMinutes(1);

    /**
     * How long the data waits for a reconnect. It counts from the receipt of the notice, so a notice that is replayed late
     * still keeps the limit that Slack sets.
     */
    static final Duration KEEP_DATA = Duration.ofDays(7);

    private final ConnectionService connectionService;
    private final ConnectionLifecycle connectionLifecycle;
    private final ConnectionChangeLogWriter connectionChangeLogWriter;
    private final RestoreBarrierHistory restore;
    private final CredentialReader credentials;
    private final SlackOAuthClient tokens;
    private final ConnectionProblemRecorder recorder;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final Set<Long> checking = ConcurrentHashMap.newKeySet();

    SlackBotTokenRevocationService(
            ConnectionService connectionService,
            ConnectionLifecycle connectionLifecycle,
            ConnectionChangeLogWriter connectionChangeLogWriter,
            RestoreBarrierHistory restore,
            CredentialReader credentials,
            SlackOAuthClient tokens,
            ConnectionProblemRecorder recorder,
            TransactionTemplate transactions,
            Clock clock) {
        this.connectionService = connectionService;
        this.connectionLifecycle = connectionLifecycle;
        this.connectionChangeLogWriter = connectionChangeLogWriter;
        this.restore = restore;
        this.credentials = credentials;
        this.tokens = tokens;
        this.recorder = recorder;
        this.transactions = transactions;
        this.clock = clock;
    }

    /**
     * Ends the connection of the event's workspace, only when Slack confirms that the stored bot token has ended.
     */
    public void onUninstall(String teamId, String eventType, String eventId) {
        // The event's inbox row names the workspace, so this checks the token and ends the connection of that one only.
        long workspaceId = IntegrationDispatchScope.current()
                .flatMap(scope -> Optional.ofNullable(scope.workspaceId()))
                .orElseThrow(() -> new IllegalStateException("A Slack removal requires the workspace of its event"));
        var live = connectionService
                .findByProviderAccountId(workspaceId, IntegrationKind.SLACK, teamId)
                .filter(connection -> connection.getState() == ConnectionState.ACTIVE);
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

    /**
     * Starts the check of {@link #onUninstall} without a notice, because Slack answered a call that the token has ended.
     * The refused token is already a problem of the connection, so a check that fails or does not start hides nothing.
     *
     * <p>Asynchronous, because the check calls Slack and waits for the lock of the connection.
     */
    @Async
    @EventListener
    public void onEndedToken(SlackTokenEndedEvent ended) {
        long workspaceId = ended.workspaceId();
        // After a removal Slack refuses every waiting call. One of them asks Slack, the others add nothing.
        if (!checking.add(workspaceId)) return;
        try {
            checkEndedToken(workspaceId, ended.token());
        } catch (RuntimeException e) {
            log.warn(
                    "Could not check a Slack bot token that has ended: workspaceId={}, error={}",
                    workspaceId,
                    e.getClass().getSimpleName());
        } finally {
            checking.remove(workspaceId);
        }
    }

    /**
     * Does nothing when the workspace's active connection stores another token by now, and for a connection from before
     * a restore, until an admin disconnects Slack and connects it again.
     */
    private void checkEndedToken(long workspaceId, BearerToken refused) {
        var active = connectionService
                .findActive(workspaceId, IntegrationKind.SLACK)
                .filter(connection -> storedToken(connection)
                        .filter(token -> token.token().equals(refused.token()))
                        .isPresent());
        active.ifPresent(connection -> {
            if (mayPredateARestore(connection)) return;
            String teamId = connection.getProviderAccountId();
            if (teamId == null) return;
            if (!tokens.isRevoked(teamId, refused)) {
                recorder.observeCredential(IntegrationKind.SLACK, workspaceId, refused.token(), false);
                return;
            }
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
        ConnectionFencingToken refused = connection.fencingToken();
        Instant eraseAfter =
                DeliveryInbox.current().receivedAtOr(clock.instant()).plus(KEEP_DATA);
        transactions.executeWithoutResult(status -> {
            if (!DeliveryInbox.current().claim(STEP)) return;
            // Slack sends both notices for one removal, in any order. Only the one that ends the connection reports it.
            if (connectionLifecycle.uninstallFromProvider(connection, cause, refused, eraseAfter))
                recorder.reportEnded(connection.getId(), connection.getWorkspaceId());
        });
    }

    /** The notice is about an earlier installation: Slack accepts the token that the workspace uses now. */
    private void keep(Connection connection, String eventType) {
        Instant settled = clock.instant().minus(SETTLING);
        if (DeliveryInbox.current().receivedAtOr(Instant.EPOCH).isAfter(settled))
            throw new RemovalNotSettledException();
        transactions.executeWithoutResult(status -> {
            if (!DeliveryInbox.current().claim(STEP)) return;
            connectionChangeLogWriter.recordSystemEvent(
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
