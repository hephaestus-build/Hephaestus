package de.tum.cit.aet.hephaestus.context.integrations.slack.commands.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.slack.api.model.Message;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryMarkers.Absent;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryMarkers.Complete;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryMarkers.Found;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryMarkers.Incomplete;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryMarkers.Marker;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryMarkers.SlackConversation;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryMarkers.Unknown;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryMarkers.WorkItem;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageRequests;
import de.tum.cit.aet.hephaestus.context.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService.HistoryPage;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class SlackDeliveryMarkersTest extends BaseUnitTest {
    private static final String KEY = "slack:v1:" + "a".repeat(40);
    private static final String SOURCE = "1700000000.000001";
    private static final String POST = "1700000000.000002";
    private static final String NEWER = "1700000000.000003";
    private static final SlackConversation TARGET = new SlackConversation("T1", "D1", SOURCE, SOURCE, NEWER);
    private static final MessageGrant BOT =
            new MessageGrant(7L, 42L, "T1", 1L, ConnectionPurpose.RESTORE_READBACK, "U1");

    @Mock
    private MessageRequests access;

    @Mock
    private SlackMessageService slack;

    private SlackDeliveryMarkers markers;

    @BeforeEach
    void setUp() {
        markers = new SlackDeliveryMarkers(access, slack);
    }

    @Test
    void shouldReadOnlySlackConversations() {
        assertThat(markers.reads(SlackConversation.class)).isTrue();
        assertThat(markers.reads(WorkItem.class)).isFalse();
        verifyNoInteractions(access, slack);
    }

    @Test
    void shouldReadCoverageOnALaterPage() {
        bound();
        when(slack.deliveryPage(7L, TARGET, BOT, null)).thenReturn(new HistoryPage(List.of(anchor()), "next"));
        when(slack.deliveryPage(7L, TARGET, BOT, "next")).thenReturn(new HistoryPage(List.of(post(POST)), null));

        assertThat(markers.read(7L, TARGET))
                .isEqualTo(new Complete(
                        List.of(new Marker(KEY, POST, null, null, null, null, "answer", List.of(SOURCE), false))));
        assertThat(markers.find(7L, TARGET, KEY)).isEqualTo(new Found(POST, List.of()));
    }

    @Test
    void shouldReportAbsenceAfterACompleteRead() {
        bound();
        var foreign = post(POST);
        foreign.setUser("U2");
        when(slack.deliveryPage(7L, TARGET, BOT, null)).thenReturn(new HistoryPage(List.of(anchor(), foreign), null));

        assertThat(markers.read(7L, TARGET)).isEqualTo(new Complete(List.of()));
        assertThat(markers.find(7L, TARGET, KEY)).isEqualTo(new Absent());
    }

    @Test
    void shouldKeepHistoryHiddenWhenTheOldestVisibleMessageIsAfterTheBoundary() {
        bound();
        when(slack.deliveryPage(7L, TARGET, BOT, null)).thenReturn(new HistoryPage(List.of(post(POST)), null));
        when(slack.deliveryConversationCreatedAt(7L, "D1", BOT))
                .thenReturn(Optional.of(Instant.ofEpochSecond(1_699_999_999L)));

        assertThat(markers.read(7L, TARGET)).isEqualTo(new Incomplete("history-hidden"));
        assertThat(markers.find(7L, TARGET, "slack:v1:" + "b".repeat(40))).isEqualTo(new Unknown("history-hidden"));
    }

    @Test
    void shouldFindAVisibleMatchInAHiddenWindow() {
        bound();
        when(slack.deliveryPage(7L, TARGET, BOT, null)).thenReturn(new HistoryPage(List.of(post(POST)), null));
        when(slack.deliveryConversationCreatedAt(7L, "D1", BOT))
                .thenReturn(Optional.of(Instant.ofEpochSecond(1_699_999_999L)));

        assertThat(markers.read(7L, TARGET)).isEqualTo(new Incomplete("history-hidden"));
        assertThat(markers.find(7L, TARGET, KEY)).isEqualTo(new Found(POST, List.of()));
    }

    @Test
    void shouldCompleteAnEmptyWindowWhenTheConversationWasCreatedAfterTheBoundary() {
        bound();
        var target = new SlackConversation("T1", "D1", null, SOURCE, null);
        when(slack.deliveryPage(7L, target, BOT, null)).thenReturn(new HistoryPage(List.of(), null));
        when(slack.deliveryConversationCreatedAt(7L, "D1", BOT))
                .thenReturn(Optional.of(Instant.ofEpochSecond(1_700_000_001L)));

        assertThat(markers.read(7L, target)).isEqualTo(new Complete(List.of()));
        assertThat(markers.find(7L, target, KEY)).isEqualTo(new Absent());
    }

    @Test
    void shouldRefuseDuplicateKeysAcrossPages() {
        bound();
        when(slack.deliveryPage(7L, TARGET, BOT, null)).thenReturn(new HistoryPage(List.of(post(POST)), "next"));
        when(slack.deliveryPage(7L, TARGET, BOT, "next")).thenReturn(new HistoryPage(List.of(post(NEWER)), null));

        assertThat(markers.find(7L, TARGET, KEY)).isEqualTo(new Unknown("duplicate-key"));
        assertThat(markers.read(7L, TARGET)).isEqualTo(new Incomplete("duplicate-key"));
    }

    @Test
    void shouldKeepRateLimitedReadbackUnknownEvenAfterAMatch() {
        bound();
        when(slack.deliveryPage(7L, TARGET, BOT, null)).thenReturn(new HistoryPage(List.of(post(POST)), "next"));
        when(slack.deliveryPage(7L, TARGET, BOT, "next")).thenThrow(new SlackSendException(7L, "D1", "ratelimited"));

        assertThat(markers.find(7L, TARGET, KEY)).isEqualTo(new Unknown("ratelimited"));
    }

    @Test
    void shouldKeepAnIncompleteCursorUnknown() {
        bound();
        when(slack.deliveryPage(7L, TARGET, BOT, null)).thenReturn(new HistoryPage(List.of(), "next"));
        when(slack.deliveryPage(7L, TARGET, BOT, "next")).thenReturn(new HistoryPage(List.of(), "next"));

        assertThat(markers.find(7L, TARGET, KEY)).isEqualTo(new Unknown("history-truncated"));
    }

    @Test
    void shouldKeepAnUnmarkedBotPostUnknown() {
        bound();
        var unmarked = post(POST);
        unmarked.setMetadata(null);
        when(slack.deliveryPage(7L, TARGET, BOT, null)).thenReturn(new HistoryPage(List.of(anchor(), unmarked), null));

        assertThat(markers.find(7L, TARGET, KEY)).isEqualTo(new Unknown("unmarked-posts"));
    }

    @Test
    void shouldKeepReadbackUnknownWithoutTheTeamsBinding() {
        assertThat(markers.find(7L, TARGET, KEY)).isEqualTo(new Unknown("no-binding"));
        verifyNoInteractions(slack);
    }

    @Test
    void shouldKeepReadbackUnknownWhenTheCredentialCannotBeRead() {
        when(access.findWithBot(7L, "T1", ConnectionPurpose.RESTORE_READBACK))
                .thenThrow(new CredentialUnreadableException(42L, IntegrationKind.SLACK, new IllegalStateException()))
                .thenThrow(new MissingCredentialKeyException("no key"));

        assertThat(markers.find(7L, TARGET, KEY)).isEqualTo(new Unknown("credential-unavailable"));
        assertThat(markers.find(7L, TARGET, KEY)).isEqualTo(new Unknown("credential-unavailable"));
        verifyNoInteractions(slack);
    }

    @Test
    void shouldReportAbsenceWhenSlackHasNoDmForTheRecipient() {
        bound();
        when(slack.findDeliveryDm(7L, "T1", "U2", BOT)).thenReturn(Optional.empty());
        var target = new SlackConversation("T1", "dm-user:T1:U2", null, SOURCE, NEWER);
        assertThat(markers.find(7L, target, KEY)).isEqualTo(new Absent());
    }

    @Test
    void shouldReadHistoryInTheRecipientsExistingDm() {
        bound();
        when(slack.findDeliveryDm(7L, "T1", "U2", BOT)).thenReturn(Optional.of("D2"));
        var resolved = new SlackConversation("T1", "D2", null, SOURCE, NEWER);
        var topLevel = post(POST);
        topLevel.setThreadTs(null);
        when(slack.deliveryPage(7L, resolved, BOT, null))
                .thenReturn(new HistoryPage(List.of(anchor(), topLevel), null));
        var target = new SlackConversation("T1", "dm-user:T1:U2", null, SOURCE, NEWER);
        assertThat(markers.find(7L, target, KEY)).isEqualTo(new Found(POST, List.of()));
    }

    private void bound() {
        when(access.findWithBot(7L, "T1", ConnectionPurpose.RESTORE_READBACK)).thenReturn(Optional.of(BOT));
    }

    private static Message anchor() {
        var message = new Message();
        message.setTs(SOURCE);
        message.setUser("U2");
        return message;
    }

    private static Message post(String ts) {
        var message = new Message();
        message.setTs(ts);
        message.setThreadTs(SOURCE);
        message.setUser("U1");
        message.setMetadata(new Message.Metadata(
                DeliveryKeys.SLACK_EVENT_TYPE,
                Map.of("v", 1.0, "kind", "answer", "key", KEY, "covers", List.of(SOURCE))));
        return message;
    }
}
