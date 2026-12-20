package de.tum.cit.aet.hephaestus.integration.slack.events;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IntegrationAttentionService;
import de.tum.cit.aet.hephaestus.connections.integration.core.events.IntegrationAttentionChangedEvent;
import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.consumer.DeliveryInbox;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.slack.connect.SlackConnectionStrategy;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Handles Slack app removal: mark the connection uninstalled and purge Slack raw + derived data.
 */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@WorkspaceAgnostic("Resolves the workspace from the Slack team_id in the uninstall payload, not from a scoped read")
public class SlackUninstallService {

    private static final Logger log = LoggerFactory.getLogger(SlackUninstallService.class);

    private final SlackWorkspaceResolver workspaceResolver;
    private final ConnectionService connectionService;
    private final SlackConnectionStrategy connectionStrategy;
    private final IntegrationAttentionService attention;

    private final PrivacyJournal journal;

    public SlackUninstallService(
            SlackWorkspaceResolver workspaceResolver,
            ConnectionService connectionService,
            SlackConnectionStrategy connectionStrategy,
            IntegrationAttentionService attention,
            PrivacyJournal journal) {
        this.journal = journal;
        this.workspaceResolver = workspaceResolver;
        this.connectionService = connectionService;
        this.connectionStrategy = connectionStrategy;
        this.attention = attention;
    }

    @Transactional
    public void onUninstall(String teamId, String eventType, String eventId) {
        var workspaceOpt = workspaceResolver.resolveWorkspaceIdForUninstall(teamId);
        if (workspaceOpt.isEmpty()) {
            log.info("Slack {} for team {} — no live connection, nothing to tear down", eventType, teamId);
            return;
        }
        long workspaceId = workspaceOpt.get();
        if (!DeliveryInbox.claim("slack.uninstall")) return;
        var ref = new IntegrationRef(IntegrationKind.SLACK, workspaceId, teamId);
        // An admin can suspend the connection after it resolved. The erase below still runs, so a suspended connection
        // is disconnected and its erasure recorded too. A connection that a concurrent uninstall already disconnected
        // stays as it is; its second fact is harmless.
        connectionService.findReferenced(ref).ifPresent(connection -> {
            Connection changed = connectionService.transition(
                    connection,
                    new ConnectionService.TransitionRequest(
                            IntegrationState.UNINSTALLED,
                            "APP_UNINSTALLED".equals(eventType) || "app_uninstalled".equals(eventType)
                                    ? "APP_UNINSTALLED"
                                    : "TOKENS_REVOKED",
                            "SLACK",
                            teamId,
                            uninstallCorrelationId(teamId, eventType, eventId),
                            "Slack " + eventType + " received"));
            // The erase below removes what the connection mirrored, as a disconnect does.
            ConnectionErasures.record(journal, Objects.requireNonNull(changed.getId()), workspaceId);
            if ("tokens_revoked".equalsIgnoreCase(eventType)) {
                attention.report(
                        changed.getId(),
                        workspaceId,
                        IntegrationAttentionChangedEvent.Problem.CREDENTIAL_REVOKED,
                        false);
            }
        });
        // An uninstall erases exactly what an admin disconnect erases.
        connectionStrategy.eraseLocalData(ref);
    }

    private static String uninstallCorrelationId(String teamId, String eventType, String eventId) {
        String stableEventId = eventId == null || eventId.isBlank() ? teamId : eventId;
        return "slack-" + eventType + "-" + stableEventId;
    }
}
