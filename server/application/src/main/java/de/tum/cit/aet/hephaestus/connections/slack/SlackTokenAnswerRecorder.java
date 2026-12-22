package de.tum.cit.aet.hephaestus.connections.slack;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.egress.RestoreBarrierQuery;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationAttention;
import de.tum.cit.aet.hephaestus.platform.async.CredentialReadabilityExecutor;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;

/**
 * Records a refused token as a problem of the connection, and starts the removal check for a token that has ended. This
 * is best effort: the next answer about the same token brings it again.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
class SlackTokenAnswerRecorder implements SlackTokenAnswers {

    private static final Logger log = LoggerFactory.getLogger(SlackTokenAnswerRecorder.class);

    private final IntegrationAttention attention;
    private final ObjectProvider<SlackRemoval> removal;
    private final RestoreBarrierQuery restore;
    private final TaskExecutor recorder;
    private final TaskExecutor checks;
    private final Set<Long> checking = ConcurrentHashMap.newKeySet();

    /** @param removal absent without the server role. Looked up late, because the removal needs the Slack client. */
    SlackTokenAnswerRecorder(
            IntegrationAttention attention,
            ObjectProvider<SlackRemoval> removal,
            RestoreBarrierQuery restore,
            @Qualifier(CredentialReadabilityExecutor.BEAN_NAME) TaskExecutor recorder,
            @Qualifier(TaskExecutionAutoConfiguration.APPLICATION_TASK_EXECUTOR_BEAN_NAME) TaskExecutor checks) {
        this.attention = attention;
        this.removal = removal;
        this.restore = restore;
        this.recorder = recorder;
        this.checks = checks;
    }

    @Override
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

    /** When nothing can check the removal now, the admins get the warning about a refused token. */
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
                    // A restored token can be older than the one that the workspace uses, and the restore checks call
                    // Slack with it. Its end must not erase what the restore brought back while those checks run.
                    if (restore.isUp()) record(workspaceId, token, true);
                    else slack.onEndedToken(workspaceId, new BearerToken(token, null));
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
}
