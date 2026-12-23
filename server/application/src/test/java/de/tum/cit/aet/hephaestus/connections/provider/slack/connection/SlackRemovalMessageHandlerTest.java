package de.tum.cit.aet.hephaestus.connections.provider.slack.connection;

import static de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt.handle;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.inbox.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.connections.inbox.PayloadParsingException;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class SlackRemovalMessageHandlerTest extends BaseUnitTest {

    @Mock
    private SlackBotTokenRevocationService botTokenRevocationService;

    private SlackAppUninstalledEventHandler appUninstalledHandler;
    private SlackTokensRevokedEventHandler tokensRevokedHandler;

    @BeforeEach
    void setUp() {
        var deserializer = new EventPayloadDeserializer(JsonMapper.builder().build());
        appUninstalledHandler = new SlackAppUninstalledEventHandler(botTokenRevocationService);
        tokensRevokedHandler = new SlackTokensRevokedEventHandler(botTokenRevocationService);
    }

    @Test
    void uninstallEventsRouteToTeardown() {
        handle(
                appUninstalledHandler,
                inbox("{\"team_id\":\"T1\",\"event_id\":\"Ev1\",\"event\":{\"type\":\"app_uninstalled\"}}"));
        handle(
                tokensRevokedHandler,
                inbox(
                        "{\"team_id\":\"T1\",\"event_id\":\"Ev2\",\"event\":{\"type\":\"tokens_revoked\",\"tokens\":{\"bot\":[\"U9\"]}}}"));

        verify(botTokenRevocationService).onUninstall(eq("T1"), eq("app_uninstalled"), eq("Ev1"), any());
        verify(botTokenRevocationService).onUninstall(eq("T1"), eq("tokens_revoked"), eq("Ev2"), any());
    }

    @Test
    void userTokenOnlyRevocationDoesNotTearDownTheWorkspace() {
        // A member revoking their personal Sign-in-with-Slack authorization fires tokens_revoked with only
        // oauth entries; the app is still installed and the bot token is valid, so nothing may be purged.
        handle(
                tokensRevokedHandler,
                inbox(
                        "{\"team_id\":\"T1\",\"event_id\":\"Ev3\",\"event\":{\"type\":\"tokens_revoked\",\"tokens\":{\"oauth\":[\"U1\"],\"bot\":[]}}}"));

        verify(botTokenRevocationService, never()).onUninstall(anyString(), anyString(), anyString(), any());
    }

    @Test
    void shouldTakeTheTeamFromTheFirstAuthorizationWhenTheEnvelopeNamesNone() {
        handle(
                appUninstalledHandler,
                inbox(
                        "{\"authorizations\":[{\"team_id\":\"T2\"}],\"event_id\":\"Ev4\",\"event\":{\"type\":\"app_uninstalled\"}}"));

        verify(botTokenRevocationService).onUninstall(eq("T2"), eq("app_uninstalled"), eq("Ev4"), any());
    }

    @Test
    void shouldRefuseANoticeThatIsNoJson() {
        assertThatThrownBy(() -> handle(appUninstalledHandler, inbox("{not json")))
                .isInstanceOf(PayloadParsingException.class);

        verify(botTokenRevocationService, never()).onUninstall(anyString(), anyString(), anyString(), any());
    }

    private static ProviderEvent inbox(String body) {
        ProviderEvent message = mock(ProviderEvent.class);
        when(message.payload()).thenReturn(body.getBytes(StandardCharsets.UTF_8));
        return message;
    }
}
