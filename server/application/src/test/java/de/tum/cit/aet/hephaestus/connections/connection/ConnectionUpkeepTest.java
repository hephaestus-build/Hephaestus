package de.tum.cit.aet.hephaestus.connections.connection;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.WebhookRegistrar.Outcome;
import de.tum.cit.aet.hephaestus.connections.provider.TokenRenewal;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSetup;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.InstanceWebhooksFixture;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSummaryFixtures;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class ConnectionUpkeepTest extends BaseUnitTest {
    @Mock
    private WebhookSetup gitlab;

    @Mock
    private WebhookSetup outline;

    @Mock
    private TokenRenewal renewal;

    @Mock
    private TokenRenewer tokens;

    @Mock
    private SharedTokens sharedTokens;

    @Mock
    private WebhookRegistrar registrar;

    @Mock
    private ConnectionProblemService problems;

    @Mock
    private StoredConnectionQuery connections;

    @Mock
    private Workspaces workspaces;

    private final InstanceWebhooksFixture instance =
            new InstanceWebhooksFixture(new PublicApiUrls(AuthPropertiesFixture.defaults()));
    private ConnectionUpkeep upkeep;

    @BeforeEach
    void setUp() {
        lenient().when(gitlab.kind()).thenReturn(IntegrationKind.GITLAB);
        lenient().when(outline.kind()).thenReturn(IntegrationKind.OUTLINE);
        lenient().when(gitlab.isConfigured()).thenReturn(true);
        lenient().when(outline.isConfigured()).thenReturn(true);
        lenient().when(registrar.check(anyLong(), any(), anyBoolean(), any())).thenReturn(Outcome.COMPLETE);
        lenient()
                .when(registrar.checkAfterNewCredential(anyLong(), any(), anyBoolean(), any(), anyBoolean()))
                .thenReturn(Outcome.COMPLETE);
        lenient().when(connections.findActiveWorkspaceIds(any())).thenReturn(List.of(1L, 2L, 3L));
        lenient()
                .when(workspaces.find(anyLong()))
                .thenAnswer(call -> Optional.of(WorkspaceSummaryFixtures.team(call.getArgument(0))));
        lenient().when(renewal.kind()).thenReturn(IntegrationKind.GITLAB);
        upkeep = new ConnectionUpkeep(
                List.of(renewal),
                List.of(gitlab, outline),
                tokens,
                sharedTokens,
                registrar,
                problems,
                connections,
                workspaces,
                instance);
    }

    @Test
    void shouldCheckEveryFiveMinutesOnlyTheConnectionsWhoseCheckIsDue() {
        when(registrar.isDue(1L, gitlab)).thenReturn(true);
        when(registrar.isDue(3L, outline)).thenReturn(true);

        upkeep.checkMissing();

        verify(registrar).check(1L, gitlab, false, Duration.ZERO);
        verify(registrar).check(3L, outline, false, Duration.ZERO);
        verify(registrar, times(2)).check(anyLong(), any(), anyBoolean(), any());
    }

    @Test
    void shouldGoOnWithTheNextConnectionWhenOneCheckFails() {
        when(registrar.check(1L, gitlab, true, Duration.ZERO)).thenThrow(new IllegalStateException("a fault"));

        upkeep.checkAll();

        verify(registrar).check(2L, gitlab, true, Duration.ZERO);
        verify(registrar).check(3L, outline, true, Duration.ZERO);
    }

    @Test
    void shouldCheckNoConnectionOfAWorkspaceThatIsNotActive() {
        WorkspaceSummaryFixtures.suspend(workspaces, 1L);

        upkeep.checkAll();

        verify(tokens, never()).check(eq(1L), any());
        verify(registrar, never()).check(eq(1L), any(), anyBoolean(), any());
        verify(tokens).check(2L, renewal);
        verify(registrar).check(2L, gitlab, true, Duration.ZERO);
    }

    @Test
    void shouldAskNothingAboutAWorkspaceWithoutAConnectionOfTheTool() {
        when(connections.findActiveWorkspaceIds(IntegrationKind.GITLAB)).thenReturn(List.of(1L));
        when(connections.findActiveWorkspaceIds(IntegrationKind.OUTLINE)).thenReturn(List.of(3L));

        upkeep.checkMissing();

        verify(tokens).isDue(1L, renewal);
        verify(registrar).isDue(1L, gitlab);
        verify(registrar).isDue(3L, outline);
        verifyNoMoreInteractions(tokens, registrar);
        verify(workspaces, never()).find(2L);
    }

    /** The first webhook that a provider reports decides which address the database belongs to. */
    @Test
    void shouldReadTheWebhooksOfEachConnectionWhileNoAddressIsStored() {
        instance.becomeUndecided();

        upkeep.checkMissing();

        verify(registrar).check(1L, gitlab, true, Duration.ZERO);
        verify(registrar).check(2L, gitlab, true, Duration.ZERO);
        verify(registrar).check(3L, outline, true, Duration.ZERO);
    }

    @Test
    void shouldCheckNothingEveryFiveMinutesWhileTheServerMayChangeNothingAtAProvider() {
        instance.hold();
        lenient().when(registrar.isDue(1L, gitlab)).thenReturn(true);
        lenient().when(registrar.isDueAgain(1L, gitlab)).thenReturn(true);

        upkeep.checkMissing();
        upkeep.onCredentialsReplaced(replaced(ConnectionProblemType.CREDENTIAL_REFUSED));
        upkeep.onActivated(new ConnectionLifecycleEvent.Activated(5L, 1L, IntegrationKind.GITLAB));

        verify(registrar, never()).check(anyLong(), any(), anyBoolean(), any());
        verify(registrar, never()).checkAfterNewCredential(anyLong(), any(), anyBoolean(), any(), anyBoolean());
        verify(problems).reportRestoredAccess(replaced(ConnectionProblemType.CREDENTIAL_REFUSED));
    }

    /** The check of a token changes the connection, and a webhook that was created before that is not kept. */
    @Test
    void shouldCheckTheTokenOfANewConnectionBeforeItsWebhooks() {
        upkeep.onActivated(new ConnectionLifecycleEvent.Activated(5L, 1L, IntegrationKind.GITLAB));

        var order = inOrder(tokens, registrar);
        order.verify(tokens).check(1L, renewal);
        order.verify(registrar).check(eq(1L), eq(gitlab), eq(false), any());
        verify(registrar, never()).check(anyLong(), eq(outline), anyBoolean(), any());
    }

    @Test
    void shouldCheckTheWebhooksOfOneConnectionAtOnceWhenItGetsANewCredential() {
        when(registrar.isDueAgain(1L, gitlab)).thenReturn(true);

        upkeep.onCredentialsReplaced(replaced(null));

        verify(registrar).checkAfterNewCredential(eq(1L), eq(gitlab), eq(false), any(), eq(false));
        verify(registrar, never()).isDueAgain(anyLong(), eq(outline));
        verifyNoInteractions(problems);
    }

    /** A sync before the check could miss a change that comes before the new webhook. */
    @Test
    void shouldReportTheRestoredAccessOnceAndOnlyAfterTheCheckOfTheWebhooks() {
        when(registrar.isDueAgain(1L, gitlab)).thenReturn(true);

        upkeep.onCredentialsReplaced(replaced(ConnectionProblemType.CREDENTIAL_REFUSED));

        var order = inOrder(registrar, problems);
        order.verify(registrar).checkAfterNewCredential(eq(1L), eq(gitlab), eq(false), any(), eq(true));
        order.verify(problems).reportRestoredAccess(replaced(ConnectionProblemType.CREDENTIAL_REFUSED));
        verifyNoMoreInteractions(problems);
    }

    @Test
    void shouldReportTheRestoredAccessWhenTheCheckOfTheWebhooksFails() {
        when(registrar.isDueAgain(1L, gitlab)).thenThrow(new IllegalStateException("a fault"));

        upkeep.onCredentialsReplaced(replaced(ConnectionProblemType.CREDENTIAL_UNREADABLE));

        verify(problems).reportRestoredAccess(replaced(ConnectionProblemType.CREDENTIAL_UNREADABLE));
    }

    @Test
    void shouldReportNoRestoredAccessOfAWorkspaceThatIsNotActive() {
        WorkspaceSummaryFixtures.suspend(workspaces, 1L);

        upkeep.onCredentialsReplaced(replaced(ConnectionProblemType.CREDENTIAL_REFUSED));

        verifyNoInteractions(problems);
    }

    @Test
    void shouldReadTheWebhookAtOnceWhenANewCredentialArrivesWhileNoAddressIsStored() {
        instance.becomeUndecided();

        upkeep.onCredentialsReplaced(replaced(null));

        verify(registrar).checkAfterNewCredential(eq(1L), eq(gitlab), eq(true), any(), eq(false));
        verify(registrar, times(1)).checkAfterNewCredential(anyLong(), any(), anyBoolean(), any(), anyBoolean());
    }

    /** The automatic renewal of a token stores a new credential too. */
    @Test
    void shouldAskTheProviderNothingWhenANewCredentialFindsNothingDue() {
        upkeep.onCredentialsReplaced(replaced(null));

        verify(tokens, never()).check(anyLong(), any());
        verify(registrar, never()).checkAfterNewCredential(anyLong(), any(), anyBoolean(), any(), anyBoolean());
    }

    @Test
    void shouldLookEveryFiveMinutesOnlyAtTheTokensThatAreDue() {
        when(tokens.isDue(2L, renewal)).thenReturn(true);

        upkeep.checkMissing();

        verify(tokens).check(2L, renewal);
        verify(tokens, times(1)).check(anyLong(), any());
    }

    @Test
    void shouldCompareTheTokensBeforeItLooksAtOne() {
        upkeep.checkAll();

        var order = inOrder(sharedTokens, tokens, registrar);
        order.verify(sharedTokens).compare(IntegrationKind.GITLAB);
        order.verify(tokens).check(1L, renewal);
        order.verify(tokens).check(3L, renewal);
        order.verify(registrar).check(1L, gitlab, true, Duration.ZERO);
    }

    @Test
    void shouldGoOnWhenTheComparisonOrOneTokenFails() {
        when(sharedTokens.compare(IntegrationKind.GITLAB)).thenThrow(new IllegalStateException("database unavailable"));
        doThrow(new IllegalStateException("a fault")).when(tokens).check(1L, renewal);

        upkeep.checkAll();

        verify(tokens).check(2L, renewal);
        verify(registrar).check(1L, gitlab, true, Duration.ZERO);
    }

    @Test
    void shouldAskNothingAboutAToolThatThisServerCannotNameWebhooksFor() {
        when(gitlab.isConfigured()).thenReturn(false);
        when(outline.isConfigured()).thenReturn(false);

        upkeep.checkMissing();
        upkeep.checkAll();
        upkeep.onActivated(new ConnectionLifecycleEvent.Activated(5L, 1L, IntegrationKind.GITLAB));

        verifyNoInteractions(registrar);
    }

    /** Figma has no webhook for each connection and a token that Hephaestus does not renew. It brings neither contract. */
    @Test
    void shouldAskNothingAboutAToolWithoutWebhooksAndRenewal() {
        upkeep.onActivated(new ConnectionLifecycleEvent.Activated(5L, 1L, IntegrationKind.FIGMA));

        verifyNoInteractions(registrar, tokens);
    }

    private static ConnectionCredentialsReplacedEvent replaced(@Nullable ConnectionProblemType endedProblem) {
        return new ConnectionCredentialsReplacedEvent(5L, 1L, IntegrationKind.GITLAB, endedProblem, null);
    }
}
