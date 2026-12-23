package de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** GitLab credential observations. {@link ConnectionProblemRecorder#observeCredential} owns the refusal rule. */
@Service
@RequiredArgsConstructor
public class GitLabCredentialHealth {
    private final ConnectionProblemRecorder recorder;

    public void observe(long workspaceId, String token, boolean refused) {
        recorder.observeCredential(IntegrationKind.GITLAB, workspaceId, token, refused);
    }
}
