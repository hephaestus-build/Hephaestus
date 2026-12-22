package de.tum.cit.aet.hephaestus.connections.provider.slack.connection;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.event.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.connections.event.PayloadParsingException;
import de.tum.cit.aet.hephaestus.connections.event.ProviderEvent;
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
        appUninstalledHandler = new SlackAppUninstalledEventHandler(botTokenRevocationService, deserializer);
        tokensRevokedHandler = new SlackTokensRevokedEventHandler(botTokenRevocationService, deserializer);
    }

    @Test
    void uninstallEventsRouteToTeardown() {
        appUninstalledHandler.onMessage(
                inbox("{\"team_id\":\"T1\",\"event_id\":\"Ev1\",\"event\":{\"type\":\"app_uninstalled\"}}"));
        tokensRevokedHandler.onMessage(
                inbox(
                        "{\"team_id\":\"T1\",\"event_id\":\"Ev2\",\"event\":{\"type\":\"tokens_revoked\",\"tokens\":{\"bot\":[\"U9\"]}}}"));

        verify(botTokenRevocationService).onUninstall("T1", "app_uninstalled", "Ev1");
        verify(botTokenRevocationService).onUninstall("T1", "tokens_revoked", "Ev2");
    }

    @Test
    void userTokenOnlyRevocationDoesNotTearDownTheWorkspace() {
        // A member revoking their personal Sign-in-with-Slack authorization fires tokens_revoked with only
        // oauth entries; the app is still installed and the bot token is valid, so nothing may be purged.
        tokensRevokedHandler.onMessage(
                inbox(
                        "{\"team_id\":\"T1\",\"event_id\":\"Ev3\",\"event\":{\"type\":\"tokens_revoked\",\"tokens\":{\"oauth\":[\"U1\"],\"bot\":[]}}}"));

        verify(botTokenRevocationService, never()).onUninstall(anyString(), anyString(), anyString());
    }

    @Test
    void shouldTakeTheTeamFromTheFirstAuthorizationWhenTheEnvelopeNamesNone() {
        appUninstalledHandler.onMessage(
                inbox(
                        "{\"authorizations\":[{\"team_id\":\"T2\"}],\"event_id\":\"Ev4\",\"event\":{\"type\":\"app_uninstalled\"}}"));

        verify(botTokenRevocationService).onUninstall("T2", "app_uninstalled", "Ev4");
    }

    @Test
    void shouldRefuseANoticeThatIsNoJson() {
        assertThatThrownBy(() -> appUninstalledHandler.onMessage(inbox("{not json")))
                .isInstanceOf(PayloadParsingException.class);

        verify(botTokenRevocationService, never()).onUninstall(anyString(), anyString(), anyString());
    }

    private static ProviderEvent inbox(String body) {
        ProviderEvent message = mock(ProviderEvent.class);
        when(message.payload()).thenReturn(body.getBytes(StandardCharsets.UTF_8));
        return message;
    }
}
