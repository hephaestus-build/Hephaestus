package de.tum.cit.aet.hephaestus.connections.integrations.slack.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectedWorkspaces.Row;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.credential.SlackGrants;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.credential.SlackTokenAnswers;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class SlackScopesControllerTest extends BaseUnitTest {

    @Test
    void shouldAskTheAdminToReconnectWhenTheConnectionEndsBeforeItsTokenIsRead() {
        var workspaces = new ConnectedWorkspaces();
        var slackConnection = new Row(
                new ConnectionFencingToken(42L, IntegrationKind.SLACK, 1L, 1L),
                new SlackConfig("T1", null, null),
                new BearerToken("synthetic-token", null));
        var reads = new AtomicInteger();
        workspaces.connect(17L, () -> reads.incrementAndGet() == 1 ? slackConnection : null);
        var slack = mock(SlackOAuthClient.class);
        var answers = mock(SlackTokenAnswers.class);
        var controller = new SlackScopesController(new SlackGrants(workspaces.query(), workspaces), answers, slack);
        var workspace = new WorkspaceContext(17L, "workspace", "Workspace", null, null, Set.of());

        var refusal = catchThrowableOfType(SlackOAuthException.class, () -> controller.getSlackScopes(workspace));

        assertThat(refusal.error()).isEqualTo("no_active_slack_connection");
        assertThat(reads).as("one read for the connection, one for its token").hasValue(2);
        verifyNoInteractions(slack, answers);
    }
}
