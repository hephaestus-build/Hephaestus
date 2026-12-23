package de.tum.cit.aet.hephaestus.connections.connection;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.WebhookRegistrar.Outcome;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSetup;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.InstanceWebhooksFixture;
import de.tum.cit.aet.hephaestus.workspaces.spi.ActiveWorkspaceIds;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class WebhookScheduleTest extends BaseUnitTest {
    @Mock
    private WebhookSetup gitlab;

    @Mock
    private WebhookSetup outline;

    @Mock
    private WebhookRegistrar registrar;

    @Mock
    private ActiveWorkspaceIds workspaces;

    private final InstanceWebhooksFixture instance =
            new InstanceWebhooksFixture(new PublicApiUrls(AuthPropertiesFixture.defaults()));
    private WebhookSchedule schedule;

    @BeforeEach
    void setUp() {
        lenient().when(gitlab.kind()).thenReturn(IntegrationKind.GITLAB);
        lenient().when(outline.kind()).thenReturn(IntegrationKind.OUTLINE);
        lenient().when(gitlab.isConfigured()).thenReturn(true);
        lenient().when(outline.isConfigured()).thenReturn(true);
        lenient().when(registrar.check(anyLong(), any(), anyBoolean(), any())).thenReturn(Outcome.COMPLETE);
        lenient().when(workspaces.activeWorkspaceIds()).thenReturn(List.of(1L, 2L, 3L));
        schedule = new WebhookSchedule(List.of(gitlab, outline), registrar, workspaces, instance, instance);
    }

    @Test
    void shouldCheckEveryFiveMinutesOnlyTheConnectionsWhoseCheckIsDue() {
        when(registrar.isDue(1L, gitlab)).thenReturn(true);
        when(registrar.isDue(3L, outline)).thenReturn(true);

        schedule.registerMissing();

        verify(registrar).check(1L, gitlab, false, Duration.ZERO);
        verify(registrar).check(3L, outline, false, Duration.ZERO);
        verify(registrar, times(2)).check(anyLong(), any(), anyBoolean(), any());
    }

    @Test
    void shouldGoOnWithTheNextConnectionWhenOneCheckFails() {
        when(registrar.check(1L, gitlab, true, Duration.ZERO)).thenThrow(new IllegalStateException("a fault"));

        schedule.readBack();

        verify(registrar).check(2L, gitlab, true, Duration.ZERO);
        verify(registrar).check(3L, outline, true, Duration.ZERO);
    }

    @Test
    void shouldCheckNoConnectionOfAWorkspaceThatIsNotActive() {
        when(workspaces.activeWorkspaceIds()).thenReturn(List.of(2L));

        schedule.readBack();

        verify(registrar, never()).check(eq(1L), any(), anyBoolean(), any());
        verify(registrar).check(2L, gitlab, true, Duration.ZERO);
    }

    /** The first webhook that a provider reports decides which address the database belongs to. */
    @Test
    void shouldReadTheWebhooksOfEachConnectionWhileNoAddressIsStored() {
        instance.becomeUndecided();

        schedule.registerMissing();

        verify(registrar).check(1L, gitlab, true, Duration.ZERO);
        verify(registrar).check(2L, gitlab, true, Duration.ZERO);
        verify(registrar).check(3L, outline, true, Duration.ZERO);
    }

    @Test
    void shouldCheckNothingEveryFiveMinutesWhileTheServerMayChangeNothingAtAProvider() {
        instance.hold();
        lenient().when(registrar.isDue(1L, gitlab)).thenReturn(true);
        lenient().when(registrar.isDueAgain(1L, gitlab)).thenReturn(true);

        schedule.registerMissing();
        schedule.onCredentialsReplaced(new ConnectionCredentialsReplacedEvent(5L, 1L, IntegrationKind.GITLAB));
        schedule.onActivated(new ConnectionLifecycleEvent.Activated(5L, 1L, IntegrationKind.GITLAB));

        verify(registrar, never()).check(anyLong(), any(), anyBoolean(), any());
    }

    @Test
    void shouldCheckAConnectionThatStartsAgainWhenItsFirstTokenCheckChangedIt() {
        when(registrar.check(eq(1L), eq(gitlab), eq(false), any()))
                .thenReturn(Outcome.SUPERSEDED)
                .thenReturn(Outcome.COMPLETE);

        schedule.onActivated(new ConnectionLifecycleEvent.Activated(5L, 1L, IntegrationKind.GITLAB));

        verify(registrar, times(2)).check(eq(1L), eq(gitlab), eq(false), any());
        verify(registrar, never()).check(anyLong(), eq(outline), anyBoolean(), any());
    }

    @Test
    void shouldCheckTheWebhooksOfOneConnectionAtOnceWhenItGetsANewCredential() {
        when(registrar.isDueAgain(1L, gitlab)).thenReturn(true);

        schedule.onCredentialsReplaced(new ConnectionCredentialsReplacedEvent(5L, 1L, IntegrationKind.GITLAB));

        verify(registrar).check(eq(1L), eq(gitlab), eq(false), any());
        verify(registrar, never()).isDueAgain(anyLong(), eq(outline));
    }

    @Test
    void shouldReadTheWebhookAtOnceWhenANewCredentialArrivesWhileNoAddressIsStored() {
        instance.becomeUndecided();

        schedule.onCredentialsReplaced(new ConnectionCredentialsReplacedEvent(5L, 1L, IntegrationKind.GITLAB));

        verify(registrar).check(eq(1L), eq(gitlab), eq(true), any());
        verify(registrar, times(1)).check(anyLong(), any(), anyBoolean(), any());
    }

    /** The automatic renewal of a token stores a new credential too. */
    @Test
    void shouldAskTheProviderNothingWhenANewCredentialFindsEveryWebhookConfirmed() {
        schedule.onCredentialsReplaced(new ConnectionCredentialsReplacedEvent(5L, 1L, IntegrationKind.GITLAB));

        verify(registrar, never()).check(anyLong(), any(), anyBoolean(), any());
    }

    @Test
    void shouldAskNothingAboutAToolThatThisServerCannotNameWebhooksFor() {
        when(gitlab.isConfigured()).thenReturn(false);
        when(outline.isConfigured()).thenReturn(false);

        schedule.registerMissing();
        schedule.readBack();
        schedule.onActivated(new ConnectionLifecycleEvent.Activated(5L, 1L, IntegrationKind.GITLAB));

        verifyNoInteractions(registrar);
    }

    /** Figma has no webhook for each connection, so it brings no {@link WebhookSetup}. */
    @Test
    void shouldAskNothingAboutAToolWithoutWebhooks() {
        schedule.onActivated(new ConnectionLifecycleEvent.Activated(5L, 1L, IntegrationKind.FIGMA));

        verifyNoInteractions(registrar);
    }
}
