package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionAuthorizations;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceActivity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A Slack request checks the connection generation, so a resume must never restore the old one (ADR 0134). */
@Component
@RequiredArgsConstructor
class SlackAuthorizationExpiry implements WorkspaceActivity {
    private final ConnectionAuthorizations connections;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void workspaceLeftActive(long workspaceId) {
        connections.end(workspaceId, IntegrationKind.SLACK);
    }
}
