package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLookup;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLookup.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLookup.Recipients;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionMetricNames;
import de.tum.cit.aet.hephaestus.connections.inbox.InboxArrivals.Arrival;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver.Reception;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver.Reception.Stored;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedEvent;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/** What the inbox stores for the connections that it is told of. PostgreSQL tests prove locking and deduplication. */
class ProviderEventReceiverTest extends BaseUnitTest {
    private static final IntegrationKind KIND = IntegrationKind.GITLAB;
    private static final String SUBJECT = "gitlab.?connection.11.push";
    private static final byte[] BODY = "{\"private\":\"work\"}".getBytes(StandardCharsets.UTF_8);
    private static final ActiveConnection FIRST = new ActiveConnection(7, 11, "https://gitlab.example.test", 3);
    private static final ActiveConnection SECOND = new ActiveConnection(8, 12, "https://other.example.test", 5);

    private final ProviderEventStore store = mock(ProviderEventStore.class);
    private final InboxArrivals inboxArrivals = mock(InboxArrivals.class);
    private final ProviderEventHandlerResolver resolver = mock(ProviderEventHandlerResolver.class);
    private final ConnectionLookup connections = mock(ConnectionLookup.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final List<ProviderEventReceiver> receivers = new ArrayList<>();

    @AfterEach
    void closeReceivers() {
        receivers.forEach(ProviderEventReceiver::close);
        meters.close();
    }

    @Test
    void shouldStoreOneEventForEachConnectionWithTheServerOfThatConnection() {
        found(List.of(FIRST, SECOND), List.of());
        when(store.store(anyList())).thenReturn(2);
        var headers = Map.of(ProviderEvent.SOURCE_SERVER_URL, "https://forged.example.test", "Kept", "yes");

        assertThat(receive(receiver(), headers)).isEqualTo(new Stored(2));

        var arrivals = arrivals();
        assertThat(arrivals).extracting(Arrival::workspaceId).containsExactly(7L, 8L);
        assertThat(arrivals).allSatisfy(arrival -> {
            assertThat(arrival.provider()).isEqualTo(KIND);
            assertThat(arrival.subject()).isEqualTo(SUBJECT);
            assertThat(arrival.deliveryKey()).isEqualTo("delivery");
            assertThat(arrival.payload()).isEqualTo(BODY);
            assertThat(arrival.headers()).containsEntry("Kept", "yes");
        });
        assertThat(arrivals)
                .extracting(arrival -> arrival.headers().get(ProviderEvent.SOURCE_SERVER_URL))
                .containsExactly("https://gitlab.example.test", "https://other.example.test");
    }

    @Test
    void shouldCountEachRefusalAndStoreNoPayload() {
        found(List.of(), List.of("no-subscription", "connection-not-active"));

        assertThat(receive(receiver(), Map.of())).isEqualTo(new Stored(0));

        assertThat(arrivals()).isEmpty();
        for (String reason : List.of("no-subscription", "connection-not-active")) {
            assertThat(meters.get(ConnectionMetricNames.WEBHOOK_REJECTED)
                            .tags("provider", "gitlab", "reason", reason)
                            .counter()
                            .count())
                    .isEqualTo(1);
        }
    }

    @Test
    void shouldStoreAnEventAboutAnInstallationOnceAndForNoWorkspace() {
        when(connections.recipients(eq(KIND), any()))
                .thenReturn(new Recipients.Installation("https://gitlab.example.test"));
        when(store.store(anyList())).thenReturn(1);

        assertThat(receive(receiver(), Map.of())).isEqualTo(new Stored(1));

        assertThat(arrivals()).singleElement().satisfies(arrival -> {
            assertThat(arrival.workspaceId()).isNull();
            assertThat(arrival.headers()).containsEntry(ProviderEvent.SOURCE_SERVER_URL, "https://gitlab.example.test");
        });
    }

    @Test
    void shouldStoreTheLifecycleOfTheConnectionWithTheDeliveryOfAHook() {
        found(List.of(FIRST), List.of());

        receive(
                receiver(),
                Map.of(ProviderEvent.ROUTE_REGISTRATION, "registration", ProviderEvent.ROUTE_LIFECYCLE, "99"));

        assertThat(arrivals())
                .singleElement()
                .satisfies(arrival -> assertThat(arrival.headers())
                        .containsEntry(ProviderEvent.ROUTE_REGISTRATION, "registration")
                        .containsEntry(ProviderEvent.ROUTE_LIFECYCLE, "3"));
    }

    @Test
    void shouldAskForNoConnectionOfAnEventThatNothingReads() {
        var receiver = receiver();
        when(resolver.dispatch(SUBJECT)).thenReturn(Optional.empty());
        when(resolver.unhandledEventLabel(KIND, SUBJECT)).thenReturn("push");

        assertThat(receive(receiver, Map.of())).isEqualTo(new Reception.Unread("push"));

        verifyNoInteractions(connections, store, inboxArrivals);
    }

    @Test
    void shouldPassOnAFailureOfTheDatabase() {
        var failure = new DataAccessResourceFailureException("database unavailable");
        when(connections.recipients(any(), any())).thenThrow(failure);

        assertThatThrownBy(() -> receive(receiver(), Map.of())).isSameAs(failure);

        verify(store, never()).store(anyList());
    }

    @Test
    void shouldAskTheAdmissionAboutTheEventOfEachConnectionAndCountTheRowsThatStay() {
        found(List.of(FIRST, SECOND), List.of());
        ProviderEventAdmission<?> admission = mock(ProviderEventAdmission.class);
        when(admission.kind()).thenReturn(KIND);
        when(admission.onlyEvent()).thenReturn(Optional.empty());
        when(inboxArrivals.receive(eq(11L), any(), eq(admission))).thenReturn(true);
        when(inboxArrivals.receive(eq(12L), any(), eq(admission))).thenReturn(false);

        assertThat(receive(receiver(admission), Map.of())).isEqualTo(new Stored(1));

        var arrival = ArgumentCaptor.forClass(Arrival.class);
        verify(inboxArrivals).receive(eq(11L), arrival.capture(), eq(admission));
        assertThat(arrival.getValue().payload()).isEqualTo(BODY);
        verify(inboxArrivals).receive(eq(12L), any(), eq(admission));
        assertThat(arrivals()).isEmpty();
    }

    @Test
    void shouldAskOnlyTheAdmissionOfAnEventThatHasOne() {
        found(List.of(FIRST), List.of());
        var click = new EventTypeKey(KIND, "click");
        when(resolver.parse(SUBJECT)).thenReturn(Optional.of(click));
        ProviderEventAdmission<?> others = mock(ProviderEventAdmission.class);
        when(others.kind()).thenReturn(KIND);
        when(others.onlyEvent()).thenReturn(Optional.empty());
        ProviderEventAdmission<?> clicks = mock(ProviderEventAdmission.class);
        when(clicks.kind()).thenReturn(KIND);
        when(clicks.onlyEvent()).thenReturn(Optional.of(click));
        when(inboxArrivals.receive(eq(11L), any(), eq(clicks))).thenReturn(true);
        var receiver = receiver(others, clicks);
        var withoutClicks = receiver(others);
        when(resolver.dispatch(SUBJECT)).thenReturn(Optional.empty());
        when(resolver.unhandledEventLabel(KIND, SUBJECT)).thenReturn("click");

        assertThat(receive(receiver, Map.of())).isEqualTo(new Stored(1));
        assertThat(receive(withoutClicks, Map.of())).isEqualTo(new Reception.Unread("click"));

        verify(inboxArrivals, never()).receive(anyLong(), any(), eq(others));
    }

    private void found(List<ActiveConnection> active, List<String> refusals) {
        when(connections.recipients(eq(KIND), any())).thenReturn(new Recipients.Connections(active, refusals));
    }

    private static Reception receive(ProviderEventReceiver receiver, Map<String, String> headers) {
        return receiver.receive(KIND, new VerifiedEvent(SUBJECT, null, false, headers), "delivery", BODY);
    }

    private ProviderEventReceiver receiver(ProviderEventAdmission<?>... admissions) {
        var manager = mock(PlatformTransactionManager.class);
        lenient().when(manager.getTransaction(any())).thenAnswer(ignored -> new SimpleTransactionStatus());
        lenient().when(resolver.dispatch(SUBJECT)).thenReturn(Optional.of(mock(ProviderEventHandler.class)));
        var receiver = new ProviderEventReceiver(
                store,
                inboxArrivals,
                resolver,
                connections,
                meters,
                mock(EventTraceContext.class),
                new TransactionTemplate(manager),
                List.of(admissions));
        receivers.add(receiver);
        return receiver;
    }

    private List<Arrival> arrivals() {
        ArgumentCaptor<List<Arrival>> stored = ArgumentCaptor.captor();
        verify(store).store(stored.capture());
        return stored.getValue();
    }
}
