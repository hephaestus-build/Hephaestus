package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.context.connections.connection.ProviderUninstalls;
import de.tum.cit.aet.hephaestus.context.connections.connection.ProviderUninstalls.Report;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential.SlackTokenAnswer;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential.SlackTokenEndedEvent;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ActiveWorkspaceIds;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RestoreBarrierHistory;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.TransientFailure;
import java.io.Serial;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Handles a Slack notice that the app was removed or its bot token revoked, and a call that Slack refuses because the
 * token has ended. The notice names no installation: its time
 * is the time of dispatch, in whole seconds, and Slack does not guarantee its order. So it only starts a check. Slack's
 * answer about the stored token decides, outside a transaction, and the removal rechecks that token under the row lock.
 *
 * <p>Only the answer that the token has ended removes the connection. If Slack does not accept the token and does not say
 * so, the connection gets a problem: the admins get a warning, nothing uses the data ({@link MessageTeams#findUse}), and
 * nothing dates its erasure. {@link #checkRefusedTokens} asks until Slack accepts the token or says that it has ended. An
 * admin can end the wait with a reconnect or a disconnect.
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

    private final StoredConnectionQuery connections;
    private final ProviderUninstalls uninstalls;
    private final RestoreBarrierHistory restore;
    private final StoredCredentials credentials;
    private final SlackOAuthClient tokens;
    private final ConnectionProblemRecorder recorder;
    private final ActiveWorkspaceIds workspaces;
    private final WorkspaceLocks workspaceLocks;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final Set<Long> checking = ConcurrentHashMap.newKeySet();

    SlackBotTokenRevocationService(
            StoredConnectionQuery connections,
            ProviderUninstalls uninstalls,
            RestoreBarrierHistory restore,
            StoredCredentials credentials,
            SlackOAuthClient tokens,
            ConnectionProblemRecorder recorder,
            ActiveWorkspaceIds workspaces,
            WorkspaceLocks workspaceLocks,
            TransactionTemplate transactions,
            Clock clock) {
        this.connections = connections;
        this.uninstalls = uninstalls;
        this.restore = restore;
        this.credentials = credentials;
        this.tokens = tokens;
        this.recorder = recorder;
        this.workspaces = workspaces;
        this.workspaceLocks = workspaceLocks;
        this.transactions = transactions;
        this.clock = clock;
    }

    /**
     * Ends the connection of the event's workspace, only when Slack confirms that the stored bot token has ended.
     */
    public void onUninstall(Event delivery, String teamId, String eventType, String eventId, EventSteps attempt) {
        // The event's inbox row names the workspace, so this checks the token and ends the connection of that one only.
        Long workspaceId = delivery.workspaceId();
        if (workspaceId == null) throw new IllegalStateException("A Slack removal requires its event workspace");
        var live = connections
                .findActive(workspaceId, IntegrationKind.SLACK)
                .filter(connection -> teamId.equals(teamOf(connection)))
                .orElse(null);
        if (live == null) {
            log.info("Slack {} for team {} — no live connection, nothing to tear down", eventType, teamId);
            return;
        }
        BearerToken token = storedToken(live);
        if (token == null) throw new IllegalStateException("No stored bot token to check with Slack");
        var check = tokens.check(teamId, token);
        switch (check.answer()) {
            case ENDED ->
                remove(
                        live,
                        new Report(
                                "app_uninstalled".equalsIgnoreCase(eventType) ? "APP_UNINSTALLED" : "TOKENS_REVOKED",
                                uninstallCorrelationId(teamId, eventType, eventId),
                                "Slack " + eventType + " received"),
                        attempt);
            case REFUSED -> warn(live, token, eventType, check.error(), attempt);
            case ACCEPTED -> keep(live, eventType, attempt);
            case OTHER -> throw new IllegalStateException("Slack said nothing about the bot token");
        }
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
        checkAgain(ended.workspaceId(), ended.token());
    }

    /**
     * Asks Slack again about each token that it refused, because no sync asks meanwhile. A suspended workspace waits until
     * it is resumed: nothing uses its data, and no admin can disconnect it.
     */
    @OrganizationJob
    @Scheduled(fixedDelayString = "PT10M", initialDelayString = "PT5M")
    @SchedulerLock(name = "slack-refused-tokens", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void checkRefusedTokens() {
        for (long workspaceId : connections.findActiveWorkspaceIds(IntegrationKind.SLACK)) {
            if (workspaces.isActive(workspaceId)) checkAgain(workspaceId, null);
        }
    }

    private void checkAgain(long workspaceId, @Nullable BearerToken refused) {
        // After a removal Slack refuses every waiting call. One of them asks Slack, the others add nothing.
        if (!checking.add(workspaceId)) return;
        try {
            OrganizationJobs.workspace(workspaceId).run(() -> checkStoredToken(workspaceId, refused));
        } catch (RuntimeException e) {
            log.warn(
                    "Could not check a Slack bot token that Slack refused: workspaceId={}, error={}",
                    workspaceId,
                    e.getClass().getSimpleName());
        } finally {
            checking.remove(workspaceId);
        }
    }

    /**
     * Does nothing when the workspace's active connection stores another token by now. It ends no connection from before a
     * restore: an admin disconnects Slack and connects it again.
     *
     * @param refused the token of the refused call, or null to ask about the stored one if it has the problem
     */
    private void checkStoredToken(long workspaceId, @Nullable BearerToken refused) {
        if (refused == null
                && connections
                        .findCredentialRefusedSince(workspaceId, IntegrationKind.SLACK)
                        .isEmpty()) return;
        var connection =
                connections.findActive(workspaceId, IntegrationKind.SLACK).orElse(null);
        String teamId = connection == null ? null : teamOf(connection);
        if (connection == null || teamId == null) return;
        var token = storedToken(connection);
        if (token == null || (refused != null && !token.token().equals(refused.token()))) return;
        var answer = tokens.check(teamId, token).answer();
        if (answer == SlackTokenAnswer.ACCEPTED)
            recorder.observeCredential(IntegrationKind.SLACK, workspaceId, token.token(), false);
        if (answer != SlackTokenAnswer.ENDED || mayPredateARestore(connection)) return;
        remove(
                connection,
                new Report(
                        "TOKENS_REVOKED",
                        // One credential ends once, so its generation names this removal.
                        "slack-token-ended-" + connection.id() + "-"
                                + connection.fencingToken().credentialGeneration(),
                        "Slack says that the bot token has ended"),
                EventSteps.untracked());
    }

    /** The token of this credential, so Slack judges no token that replaced it. */
    private @Nullable BearerToken storedToken(StoredConnection connection) {
        return credentials
                .require(connection.workspaceId(), connection.fencingToken(), ConnectionPurpose.CREDENTIAL_CHECK)
                .bearer();
    }

    private static @Nullable String teamOf(StoredConnection connection) {
        return connection.config() instanceof SlackConfig config ? config.teamId() : null;
    }

    /**
     * A restore can bring back a token that a later connect had replaced. Slack refuses it, but the app is still
     * installed, so its end must not erase what the restore brought back. Only a connect after the restore proves a new
     * token: a token that replaces another one leaves the time of the connect.
     */
    private boolean mayPredateARestore(StoredConnection connection) {
        Instant connected = connection.activatedAt();
        return restore.lastHeldSince()
                .filter(held -> connected == null || !connected.isAfter(held))
                .isPresent();
    }

    /** @param checked the connection whose token Slack judged: Connection compares it under the row lock */
    private void remove(StoredConnection checked, Report report, EventSteps attempt) {
        Instant eraseAfter = Objects.requireNonNullElseGet(attempt.eventReceipt(), clock::instant)
                .plus(KEEP_DATA);
        transactions.executeWithoutResult(status -> {
            if (!claim(checked.workspaceId(), attempt)) return;
            // Slack sends both notices for one removal, in any order. Only the one that ends the connection reports it.
            if (uninstalls.recordRefusedCredential(checked.workspaceId(), checked.fencingToken(), report, eraseAfter))
                recorder.reportEnded(checked.id(), checked.workspaceId());
        });
    }

    /** Slack can refuse the token of an app that is still installed, so this ends nothing and dates no erasure. */
    private void warn(
            StoredConnection connection,
            BearerToken token,
            String eventType,
            @Nullable String error,
            EventSteps attempt) {
        log.warn("Slack {} did not end connection {}: Slack answers {}", eventType, connection.id(), error);
        transactions.executeWithoutResult(status -> {
            if (!claim(connection.workspaceId(), attempt)) return;
            uninstalls.recordUnconfirmed(
                    connection.workspaceId(),
                    connection.id(),
                    "Slack does not accept the bot token after " + eventType + ", but does not say that it has ended: "
                            + error);
            recorder.observeCredential(IntegrationKind.SLACK, connection.workspaceId(), token.token(), true);
        });
    }

    /** The notice is about an earlier installation: Slack accepts the token that the workspace uses now. */
    private void keep(StoredConnection connection, String eventType, EventSteps attempt) {
        Instant settled = clock.instant().minus(SETTLING);
        if (Objects.requireNonNullElse(attempt.eventReceipt(), Instant.EPOCH).isAfter(settled))
            throw new RemovalNotSettledException();
        transactions.executeWithoutResult(status -> {
            if (!claim(connection.workspaceId(), attempt)) return;
            uninstalls.recordUnconfirmed(
                    connection.workspaceId(), connection.id(), "Slack still accepts the bot token after " + eventType);
        });
        log.info("Slack {} kept connection {}: Slack still accepts its bot token", eventType, connection.id());
    }

    private boolean claim(long workspaceId, EventSteps attempt) {
        // A disconnect locks the workspace before the event. Ending the connection needs the same workspace lock.
        if (attempt.eventReceipt() != null) {
            var _ = workspaceLocks.lock(workspaceId);
        }
        return attempt.claim(STEP);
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
