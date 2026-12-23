package de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** GitLab credential observations. {@link ConnectionProblemRecorder#observeCredential} owns the refusal rule. */
@Service
@RequiredArgsConstructor
public class GitLabCredentialHealth {
    private final ConnectionService connections;
    private final ConnectionProblemRecorder recorder;

    public void observe(long workspaceId, String token, boolean refused) {
        recorder.observeCredential(IntegrationKind.GITLAB, workspaceId, token, refused);
    }

    @Transactional
    public void expiring(long workspaceId, boolean expiring) {
        connections
                .findActive(workspaceId, IntegrationKind.GITLAB)
                .ifPresent(connection -> recorder.report(
                        connection.getId(), workspaceId, ConnectionProblemType.CREDENTIAL_EXPIRING, !expiring));
    }
}
