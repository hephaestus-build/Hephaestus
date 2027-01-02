package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;

/**
 * {@link ConnectionProblemRecorder#observeCredential} for a caller that must not wait for the database. This is best
 * effort: a burst can drop an answer, and the next answer about the same credential brings it again.
 */
@Component
public class CredentialObservations {

    private static final Logger log = LoggerFactory.getLogger(CredentialObservations.class);

    private final ConnectionProblemRecorder problems;
    private final TaskExecutor recorder;

    public CredentialObservations(
            ConnectionProblemRecorder problems,
            @Qualifier(CredentialReadabilityConfiguration.EXECUTOR) TaskExecutor recorder) {
        this.problems = problems;
        this.recorder = recorder;
    }

    /** @param recorded runs after the answer is recorded, and not at all when the answer is dropped or its record fails */
    public void observe(IntegrationKind kind, long workspaceId, String token, boolean refused, Runnable recorded) {
        recorder.execute(() -> {
            try {
                OrganizationJobs.workspace(workspaceId).run(() -> {
                    problems.observeCredential(kind, workspaceId, token, refused);
                    recorded.run();
                });
            } catch (RuntimeException e) {
                log.warn(
                        "Could not record or check what a provider answered about a token: kind={}, workspaceId={}, error={}",
                        kind,
                        workspaceId,
                        e.getClass().getSimpleName());
            }
        });
    }
}
