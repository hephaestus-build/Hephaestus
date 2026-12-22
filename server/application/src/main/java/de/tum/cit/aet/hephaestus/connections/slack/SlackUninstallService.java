package de.tum.cit.aet.hephaestus.connections.slack;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttention;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionCommands;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.TransitionRequest;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.inbox.DeliveryInbox;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailure;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.resource.IntegrationDispatchScope;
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
 * Handles a Slack notice that the app was removed or its bot token revoked. The notice names no installation: its time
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
    private final CredentialReader credentials;
    private final SlackTokenCheck tokens;
    private final ConnectionStrategy connectionStrategy;
    private final IntegrationAttention attention;
    private final PrivacyJournal journal;
    private final TransactionTemplate transactions;
    private final Clock clock;

    SlackUninstallService(
            ConnectionService connectionService,
            ConnectionLifecycle connectionLifecycle,
            ConnectionCommands connectionCommands,
            CredentialReader credentials,
            SlackTokenCheck tokens,
            List<ConnectionStrategy> strategies,
            IntegrationAttention attention,
            PrivacyJournal journal,
            TransactionTemplate transactions,
            Clock clock) {
        this.connectionService = connectionService;
        this.connectionLifecycle = connectionLifecycle;
        this.connectionCommands = connectionCommands;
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
        var live = connectionService
                .findReferenced(ref)
                .filter(connection -> connection.getState() == IntegrationState.ACTIVE);
        if (live.isEmpty()) {
            log.info("Slack {} for team {} — no live connection, nothing to tear down", eventType, teamId);
            return;
        }
        live.ifPresent(connection -> {
            // One row supplies the token and its generation, so the recheck compares the token that Slack judged.
            var checked = connection.grant();
            BearerToken token = credentials
                    .credentialsOf(connection)
                    .filter(BearerToken.class::isInstance)
                    .map(BearerToken.class::cast)
                    .orElseThrow(() -> new IllegalStateException("No stored bot token to check with Slack"));
            if (tokens.isRevoked(teamId, token)) {
                var request = new TransitionRequest(
                        IntegrationState.UNINSTALLED,
                        "app_uninstalled".equalsIgnoreCase(eventType) ? "APP_UNINSTALLED" : "TOKENS_REVOKED",
                        "SLACK",
                        teamId,
                        uninstallCorrelationId(teamId, eventType, eventId),
                        "Slack " + eventType + " received");
                remove(ref, connection, checked, request);
            } else {
                keep(connection, eventType);
            }
        });
    }

    private void remove(IntegrationRef ref, Connection connection, ConnectionGrant refused, TransitionRequest request) {
        transactions.executeWithoutResult(status -> {
            if (!DeliveryInbox.claim(STEP)) return;
            // Slack sends both notices for one removal, in any order. Only the one that ends the connection reports it.
            connectionLifecycle
                    .uninstallFromProvider(connection, request, refused)
                    .ifPresent(ended -> {
                        long connectionId = ended.getId();
                        connectionStrategy.eraseLocalData(ref);
                        ConnectionErasures.record(journal, connectionId, ref.workspaceId());
                        attention.report(connectionId, ref.workspaceId(), Problem.CREDENTIAL_REVOKED, false);
                    });
        });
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
