package de.tum.cit.aet.hephaestus.connections.slack.credentials;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.slack.SlackRemoval;
import de.tum.cit.aet.hephaestus.connections.slack.SlackTokenAnswer;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationAttention;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.platform.async.CredentialReadabilityExecutor;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true", matchIfMissing = false)
public class SlackCredentialProvider implements ApiCredentialProvider {

    private static final Logger log = LoggerFactory.getLogger(SlackCredentialProvider.class);

    private final ConnectionService connectionService;
    private final CredentialReader credentialReader;
    private final IntegrationAttention attention;
    private final ObjectProvider<SlackRemoval> removal;
    private final TaskExecutor recorder;
    private final TaskExecutor checks;
    private final Set<Long> checking = ConcurrentHashMap.newKeySet();

    /** @param removal absent without the server role. Looked up late, because the removal needs the Slack client. */
    public SlackCredentialProvider(
            ConnectionService connectionService,
            CredentialReader credentialReader,
            IntegrationAttention attention,
            ObjectProvider<SlackRemoval> removal,
            @Qualifier(CredentialReadabilityExecutor.BEAN_NAME) TaskExecutor recorder,
            @Qualifier(TaskExecutionAutoConfiguration.APPLICATION_TASK_EXECUTOR_BEAN_NAME) TaskExecutor checks) {
        this.connectionService = connectionService;
        this.credentialReader = credentialReader;
        this.attention = attention;
        this.removal = removal;
        this.recorder = recorder;
        this.checks = checks;
    }

    /**
     * Takes what Slack said about a stored token. This runs off the caller's thread, because the caller can hold locks
     * that a removal needs. It is best effort: the next answer about the same token brings it again.
     */
    public void answered(long workspaceId, String token, SlackTokenAnswer answer) {
        switch (answer) {
            case ACCEPTED -> record(workspaceId, token, false);
            case REFUSED -> record(workspaceId, token, true);
            case ENDED -> checkRemoval(workspaceId, token);
            case OTHER -> {}
        }
    }

    private void record(long workspaceId, String token, boolean refused) {
        recorder.execute(() -> {
            try {
                attention.observeCredential(IntegrationKind.SLACK, workspaceId, token, refused);
            } catch (RuntimeException e) {
                logFailure("record", workspaceId, e);
            }
        });
    }

    /** When nothing can check the removal, the admins get the warning about a refused token. */
    private void checkRemoval(long workspaceId, String token) {
        SlackRemoval slack = removal.getIfAvailable();
        if (slack == null) {
            record(workspaceId, token, true);
            return;
        }
        // After a removal Slack refuses every waiting call. One of them asks Slack, the others add nothing.
        if (!checking.add(workspaceId)) return;
        try {
            checks.execute(() -> {
                try {
                    slack.onEndedToken(workspaceId, new BearerToken(token, null));
                } catch (RuntimeException e) {
                    logFailure("check", workspaceId, e);
                    record(workspaceId, token, true);
                } finally {
                    checking.remove(workspaceId);
                }
            });
        } catch (TaskRejectedException full) {
            checking.remove(workspaceId);
            logFailure("check", workspaceId, full);
            record(workspaceId, token, true);
        }
    }

    private static void logFailure(String step, long workspaceId, RuntimeException e) {
        log.warn(
                "Could not {} a bot token that Slack answered about: workspaceId={}, error={}",
                step,
                workspaceId,
                e.getClass().getSimpleName());
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    public Optional<CredentialBundle> resolve(IntegrationRef ref) {
        Optional<Connection> connection = connectionService.findReferenced(ref);
        if (connection.isEmpty()) {
            log.debug("Slack credential resolve: no Connection for workspace={}", ref.workspaceId());
            return Optional.empty();
        }
        Connection conn = connection.get();
        if (conn.getCredentialsEncrypted() == null) {
            log.warn("Slack Connection {} has no credentials blob — cannot resolve bot token", conn.getId());
            return Optional.empty();
        }
        return credentialReader.credentialsOf(conn);
    }

    public Optional<CredentialReader.BoundBot> resolveActiveBinding(
            long workspaceId, long connectionId, String teamId) {
        return credentialReader.findActiveSlackBot(workspaceId, connectionId, teamId);
    }

    public Optional<CredentialReader.BoundBot> resolveRestoreTeam(long workspaceId, String teamId) {
        return credentialReader.findActiveSlackBot(workspaceId, teamId);
    }

    /** Resolve the active installation and its reply eligibility in one snapshot before any Slack call. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<BearerToken> resolveActiveTeam(long workspaceId, String teamId, BooleanSupplier eligible) {
        if (!eligible.getAsBoolean()) return Optional.empty();
        return credentialReader.findActiveBearerToken(workspaceId, IntegrationKind.SLACK, teamId);
    }
}
