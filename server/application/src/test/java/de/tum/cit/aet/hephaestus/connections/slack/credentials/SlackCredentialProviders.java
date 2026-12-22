package de.tum.cit.aet.hephaestus.connections.slack.credentials;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.slack.SlackRemoval;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationAttention;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.task.TaskExecutor;

/** Credential providers for tests that construct the Slack client by hand. */
public final class SlackCredentialProviders {
    private SlackCredentialProviders() {}

    /** What Slack answers about a token has no effect. */
    public static SlackCredentialProvider forTests(ConnectionService connections, CredentialReader credentials) {
        return forTests(connections, credentials, mock(IntegrationAttention.class), null, Runnable::run);
    }

    static SlackCredentialProvider forTests(
            ConnectionService connections,
            CredentialReader credentials,
            IntegrationAttention attention,
            @Nullable SlackRemoval removal,
            TaskExecutor checks) {
        var beans = new StaticListableBeanFactory();
        if (removal != null) beans.addBean("removal", removal);
        return new SlackCredentialProvider(
                connections, credentials, attention, beans.getBeanProvider(SlackRemoval.class), Runnable::run, checks);
    }
}
