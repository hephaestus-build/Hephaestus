package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLookup;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLookup.Recipient;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLookup.Recipients;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventAdmission;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent;
import de.tum.cit.aet.hephaestus.context.sync.inbox.InboxArrivals.Arrival;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventReceiver.Reception;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventReceiver.Reception.Stored;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
    private static final Recipient FIRST = new Recipient(7, 11, "https://gitlab.example.test", 31L, 3);
    private static final Recipient SECOND = new Recipient(8, 12, "https://other.example.test", 32L, 5);

    private static final OrganizationContext HOST = new OrganizationContext(1, "host.example", true);
    private final OrganizationJobs organizations = mock(OrganizationJobs.class);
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
        var resources = List.of("issue:1");

        assertThat(receive(receiver(), resources)).isEqualTo(new Stored(2));

        var arrivals = arrivals();
        assertThat(arrivals).extracting(Arrival::workspaceId).containsExactly(7L, 8L);
        assertThat(arrivals).extracting(a -> a.details().serverId()).containsExactly(31L, 32L);
        assertThat(arrivals).extracting(a -> a.details().connectionId()).containsExactly(11L, 12L);
        assertThat(arrivals).allSatisfy(arrival -> {
            assertThat(arrival.provider()).isEqualTo(KIND);
            assertThat(arrival.subject()).isEqualTo(SUBJECT);
            assertThat(arrival.deliveryKey()).isEqualTo("delivery");
            assertThat(arrival.payload()).isEqualTo(BODY);
            assertThat(arrival.details().about()).containsExactly("issue:1");
        });
        assertThat(arrivals)
                .extracting(arrival -> arrival.details().sourceServerUrl())
                .containsExactly("https://gitlab.example.test", "https://other.example.test");
    }

    @Test
    void shouldCountEachRefusalAndStoreNoPayload() {
        found(List.of(), List.of("no-subscription", "connection-not-active"));

        assertThat(receive(receiver(), List.of())).isEqualTo(new Stored(0));

        assertThat(arrivals()).isEmpty();
        for (String reason : List.of("no-subscription", "connection-not-active")) {
            assertThat(meters.get(InboxMetricNames.WEBHOOK_REJECTED)
                            .tags("provider", "gitlab", "reason", reason)
                            .counter()
                            .count())
                    .isEqualTo(1);
        }
    }

    @Test
    void storesTheInstallationForEachOrganizationThatUsesIt() {
        var other = new OrganizationContext(2, "team.example", false);
        when(organizations.active()).thenReturn(List.of(HOST, other));
        when(connections.recipients(eq(KIND), any())).thenAnswer(invocation -> {
            var owner = OrganizationContext.current().orElseThrow();
            return new Recipients(List.of(owner.equals(HOST) ? FIRST : SECOND), List.of());
        });
        when(store.store(anyList())).thenReturn(1);
        assertThat(installation(null)).isEqualTo(new Stored(2));
        ArgumentCaptor<List<Arrival>> stored = ArgumentCaptor.captor();
        verify(store, times(2)).store(stored.capture());
        assertThat(stored.getAllValues())
                .flatExtracting(rows -> rows)
                .extracting(Arrival::workspaceId)
                .containsExactly(7L, 8L);
    }

    @ParameterizedTest
    @CsvSource({"true, 0", "false, 1"})
    void countsARefusalOfAnInstallationOnlyWhenNoOrganizationTakesTheDelivery(boolean taken, double refused) {
        var second = new OrganizationContext(2, "team.example", false);
        var third = new OrganizationContext(3, "course.example", false);
        when(organizations.active()).thenReturn(List.of(HOST, second, third));
        when(connections.recipients(eq(KIND), any())).thenAnswer(invocation -> {
            boolean uses = taken && OrganizationContext.current().orElseThrow().equals(second);
            return uses
                    ? new Recipients(List.of(SECOND), List.of())
                    : new Recipients(List.of(), List.of("no-subscription"));
        });

        installation(null);

        assertThat(meters.counter(InboxMetricNames.WEBHOOK_REJECTED, "provider", "gitlab", "reason", "no-subscription")
                        .count())
                .isEqualTo(refused);
    }

    @Test
    void failureInOneOrganizationDoesNotPreventTheNextAndRequestsRedelivery() {
        var other = new OrganizationContext(2, "team.example", false);
        when(organizations.active()).thenReturn(List.of(HOST, other));
        when(connections.recipients(eq(KIND), any())).thenAnswer(invocation -> {
            if (OrganizationContext.current().orElseThrow().equals(HOST))
                throw new DataAccessResourceFailureException("fixture");
            return new Recipients(List.of(SECOND), List.of());
        });
        assertThatThrownBy(() -> installation(null)).isInstanceOf(DataAccessResourceFailureException.class);
        assertThat(arrivals()).extracting(Arrival::workspaceId).containsExactly(8L);
    }

    @Test
    void unknownInstallationStoresNoPersonalData() {
        when(organizations.active()).thenReturn(List.of(HOST));
        found(List.of(), List.of("no-subscription"));
        assertThat(installation(null)).isEqualTo(new Stored(0));
        assertThat(arrivals()).isEmpty();
    }

    private Reception installation(VerifiedEvent.@Nullable Work work) {
        var sender = new VerifiedEvent.Installation("https://gitlab.example.test", 42L, "42", work);
        return HOST.bind()
                .call(() -> receiver()
                        .receive(KIND, new VerifiedEvent(SUBJECT, sender, false, List.of()), "delivery", BODY));
    }

    @Test
    void shouldStoreTheLifecycleOfTheConnectionWithTheDeliveryOfAHook() {
        found(List.of(FIRST), List.of());

        var webhook = new VerifiedEvent.Webhook(
                "https://gitlab.example.test", 7L, 11L, 42L, UUID.randomUUID(), UUID.randomUUID(), null);
        HOST.bind()
                .run(() -> receiver()
                        .receive(KIND, new VerifiedEvent(SUBJECT, webhook, false, List.of()), "delivery", BODY));

        assertThat(arrivals())
                .singleElement()
                .satisfies(arrival -> assertThat(arrival.details().sender())
                        .isEqualTo(new ProviderEvent.Webhook(
                                webhook.serverUrl(), 7L, 11L, 42L, webhook.registration(), webhook.hook(), null, 3)));
    }

    @Test
    void shouldAskForNoConnectionOfAnEventThatNothingReads() {
        var receiver = receiver();
        when(resolver.dispatch(SUBJECT)).thenReturn(Optional.empty());
        when(resolver.unhandledEventLabel(KIND, SUBJECT)).thenReturn("push");

        assertThat(receive(receiver, List.of())).isEqualTo(new Reception.Unread("push"));

        verifyNoInteractions(connections, store, inboxArrivals);
    }

    @Test
    void shouldPassOnAFailureOfTheDatabase() {
        var failure = new DataAccessResourceFailureException("database unavailable");
        when(connections.recipients(any(), any())).thenThrow(failure);

        assertThatThrownBy(() -> receive(receiver(), List.of())).isSameAs(failure);

        verify(store, never()).store(anyList());
    }

    @Test
    void shouldAskTheAdmissionAboutTheEventOfEachConnectionAndCountTheRowsThatStay() {
        found(List.of(FIRST, SECOND), List.of());
        EventAdmission admission = mock(EventAdmission.class);
        when(admission.tool()).thenReturn(KIND.path());
        when(admission.onlyEvent()).thenReturn(null);
        when(inboxArrivals.receive(any(), eq(admission))).thenReturn(true, false);

        assertThat(receive(receiver(admission), List.of())).isEqualTo(new Stored(1));

        var arrival = ArgumentCaptor.forClass(Arrival.class);
        verify(inboxArrivals, times(2)).receive(arrival.capture(), eq(admission));
        assertThat(arrival.getAllValues()).extracting(Arrival::workspaceId).containsExactly(7L, 8L);
        assertThat(arrival.getAllValues())
                .allSatisfy(row -> assertThat(row.payload()).isEqualTo(BODY));
        assertThat(arrivals()).isEmpty();
    }

    @Test
    void shouldAskOnlyTheAdmissionOfAnEventThatHasOne() {
        found(List.of(FIRST), List.of());
        var click = new EventTypeKey(KIND, "click");
        when(resolver.parse(SUBJECT)).thenReturn(Optional.of(click));
        EventAdmission others = mock(EventAdmission.class);
        when(others.tool()).thenReturn(KIND.path());
        when(others.onlyEvent()).thenReturn(null);
        EventAdmission clicks = mock(EventAdmission.class);
        when(clicks.tool()).thenReturn(KIND.path());
        when(clicks.onlyEvent()).thenReturn(click.eventType());
        when(inboxArrivals.receive(any(), eq(clicks))).thenReturn(true);
        var receiver = receiver(others, clicks);
        var withoutClicks = receiver(others);
        when(resolver.dispatch(SUBJECT)).thenReturn(Optional.empty());
        when(resolver.unhandledEventLabel(KIND, SUBJECT)).thenReturn("click");

        assertThat(receive(receiver, List.of())).isEqualTo(new Stored(1));
        assertThat(receive(withoutClicks, List.of())).isEqualTo(new Reception.Unread("click"));

        verify(inboxArrivals, never()).receive(any(), eq(others));
    }

    private void found(List<Recipient> active, List<String> refusals) {
        when(connections.recipients(eq(KIND), any())).thenReturn(new Recipients(active, refusals));
    }

    private static Reception receive(ProviderEventReceiver receiver, List<String> resources) {
        return HOST.bind()
                .call(() ->
                        receiver.receive(KIND, new VerifiedEvent(SUBJECT, null, false, resources), "delivery", BODY));
    }

    private ProviderEventReceiver receiver(EventAdmission... admissions) {
        var manager = mock(PlatformTransactionManager.class);
        lenient().when(manager.getTransaction(any())).thenAnswer(ignored -> new SimpleTransactionStatus());
        lenient().when(resolver.dispatch(SUBJECT)).thenReturn(Optional.of(mock(EventHandler.class)));
        var receiver = new ProviderEventReceiver(
                store,
                inboxArrivals,
                resolver,
                connections,
                meters,
                mock(EventTraceContext.class),
                new TransactionTemplate(manager),
                List.of(admissions),
                organizations);
        receivers.add(receiver);
        return receiver;
    }

    private List<Arrival> arrivals() {
        ArgumentCaptor<List<Arrival>> stored = ArgumentCaptor.captor();
        verify(store).store(stored.capture());
        return stored.getValue();
    }
}
