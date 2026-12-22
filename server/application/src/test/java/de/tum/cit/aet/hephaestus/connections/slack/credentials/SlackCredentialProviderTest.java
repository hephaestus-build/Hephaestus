package de.tum.cit.aet.hephaestus.connections.slack.credentials;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.slack.SlackRemoval;
import de.tum.cit.aet.hephaestus.connections.slack.SlackTokenAnswer;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationAttention;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.CredentialReaders;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.ArrayList;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;

class SlackCredentialProviderTest extends BaseUnitTest {

    @Mock
    private ConnectionService connectionService;

    private CredentialBundleConverter converter;
    private SlackCredentialProvider provider;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        converter = new CredentialBundleConverter("0123456789abcdef0123456789abcdef");
        provider = SlackCredentialProviders.forTests(connectionService, CredentialReaders.forTests(converter));
    }

    private static final String TOKEN = "xoxb-stored";

    private final IntegrationAttention attention = mock(IntegrationAttention.class);
    private final SlackRemoval removal = mock(SlackRemoval.class);

    private SlackCredentialProvider answering(@Nullable SlackRemoval check, TaskExecutor checks) {
        return SlackCredentialProviders.forTests(
                connectionService, mock(CredentialReader.class), attention, check, checks);
    }

    @ParameterizedTest
    @CsvSource({"ACCEPTED,false", "REFUSED,true"})
    void shouldRecordWhetherSlackAcceptsTheTokenAndEndNothing(SlackTokenAnswer answer, boolean refused) {
        answering(removal, Runnable::run).answered(17L, TOKEN, answer);

        verify(attention).observeCredential(IntegrationKind.SLACK, 17L, TOKEN, refused);
        verifyNoInteractions(removal);
    }

    @Test
    void shouldStartTheRemovalCheckInsteadOfAWarningForAnEndedToken() {
        answering(removal, Runnable::run).answered(17L, TOKEN, SlackTokenAnswer.ENDED);

        verify(removal).onEndedToken(17L, new BearerToken(TOKEN, null));
        verifyNoInteractions(attention);
    }

    @Test
    void shouldWarnWhenTheRemovalCheckFailsOrIsAbsent() {
        doThrow(new IllegalStateException("no answer")).when(removal).onEndedToken(17L, new BearerToken(TOKEN, null));

        answering(removal, Runnable::run).answered(17L, TOKEN, SlackTokenAnswer.ENDED);
        answering(null, Runnable::run).answered(17L, TOKEN, SlackTokenAnswer.ENDED);

        verify(attention, times(2)).observeCredential(IntegrationKind.SLACK, 17L, TOKEN, true);
    }

    @Test
    void shouldWarnWhenTheRemovalCheckCannotStart() {
        answering(removal, task -> {
                    throw new TaskRejectedException("full");
                })
                .answered(17L, TOKEN, SlackTokenAnswer.ENDED);

        verify(attention).observeCredential(IntegrationKind.SLACK, 17L, TOKEN, true);
    }

    @Test
    void shouldCheckAWorkspaceOnceAtATime() {
        var waiting = new ArrayList<Runnable>();
        var provider = answering(removal, waiting::add);
        provider.answered(17L, TOKEN, SlackTokenAnswer.ENDED);
        provider.answered(17L, TOKEN, SlackTokenAnswer.ENDED);
        provider.answered(18L, TOKEN, SlackTokenAnswer.ENDED);
        assertThat(waiting).hasSize(2);

        waiting.forEach(Runnable::run);
        provider.answered(17L, TOKEN, SlackTokenAnswer.ENDED);

        assertThat(waiting).hasSize(3);
    }

    @Test
    void shouldLeaveTheTokenAloneForAnErrorAboutSomethingElse() {
        answering(removal, Runnable::run).answered(17L, TOKEN, SlackTokenAnswer.of("channel_not_found"));

        verifyNoInteractions(attention, removal);
    }

    @Test
    void activeConnection_decryptsBotToken() {
        long workspaceId = 17L;
        Workspace ws = new Workspace();
        ws.setId(workspaceId);
        Connection connection = new Connection(
                ws,
                IntegrationKind.SLACK,
                "T12345",
                new ConnectionConfig.SlackConfig("T12345", "Acme", null, Set.of()));
        connection.setCredentials(new BearerToken("xoxb-secret-bot-token", null), converter);
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        IntegrationRef ref = new IntegrationRef(IntegrationKind.SLACK, workspaceId, "T12345");
        when(connectionService.findReferenced(ref)).thenReturn(Optional.of(connection));

        Optional<CredentialBundle> resolved = provider.resolve(ref);

        assertThat(resolved).contains(new BearerToken("xoxb-secret-bot-token", null));
    }

    @Test
    void shouldReadOnlyTheOriginalTeamsCredentialForAnEligibleReply() {
        long workspaceId = 17L;
        var reader = mock(CredentialReader.class);
        var deferredProvider = SlackCredentialProviders.forTests(connectionService, reader);
        var originalToken = new BearerToken("old-installation-token", null);
        assertThat(deferredProvider.resolveActiveTeam(workspaceId, "TOLD", () -> false))
                .isEmpty();
        verifyNoInteractions(connectionService, reader);

        when(reader.findActiveBearerToken(workspaceId, IntegrationKind.SLACK, "TOLD"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(originalToken));
        assertThat(deferredProvider.resolveActiveTeam(workspaceId, "TOLD", () -> true))
                .isEmpty();
        assertThat(deferredProvider.resolveActiveTeam(workspaceId, "TOLD", () -> true))
                .contains(originalToken);
    }
}
