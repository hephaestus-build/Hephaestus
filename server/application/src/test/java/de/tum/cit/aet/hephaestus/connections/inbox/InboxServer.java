package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.connections.provider.IntegrationMessageHandler;
import de.tum.cit.aet.hephaestus.connections.provider.ProcessedEvents;
import de.tum.cit.aet.hephaestus.connections.provider.RouteAdmission;
import de.tum.cit.aet.hephaestus.connections.scm.github.GitHubSubjectParser;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.List;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import tools.jackson.databind.ObjectMapper;

/**
 * One of several servers on the test database. It has its own handlers, handler slots, claimers and meters, so two of
 * them can know different routes. The servers share only PostgreSQL and the beans of the context that keep no state.
 */
final class InboxServer implements AutoCloseable {

    final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    final IntegrationMessageDispatcher dispatcher;
    final ProviderEventStore store;
    final ProviderEventConsumer consumer;
    private final ProviderEventClaimers claimers;

    InboxServer(
            ApplicationContext context,
            ProviderEventConsumerProperties properties,
            List<RouteAdmission> admissions,
            IntegrationMessageHandler... handlers) {
        var clock = context.getBean(Clock.class);
        var subjects = new ProviderEventSubjects(List.of(new GitHubSubjectParser()));
        dispatcher =
                new IntegrationMessageDispatcher(new IntegrationMessageHandlerRegistry(List.of(handlers)), subjects);
        var notifications = new ProviderEventNotifications(null);
        var target = new ProviderEventStore(
                context.getBean(ProviderEventRepository.class),
                context.getBean(ObjectMapper.class),
                notifications,
                context.getBean(PersonDataCopyFence.class),
                subjects,
                List.of());
        // The proxy opens the transactions of the store, as in the server.
        store = (ProviderEventStore) context.getAutowireCapableBeanFactory()
                .initializeBean(target, "inboxServerStore" + System.identityHashCode(target));
        consumer = new ProviderEventConsumer(
                store,
                dispatcher,
                admissions,
                context.getBean(ProviderEventDispatch.class),
                new IntegrationPoisonHandler(properties, meters, store, clock),
                context.getBean(EventTraceContext.class),
                new IntegrationMessageMeters(meters, clock),
                mock(ProcessedEvents.class),
                notifications,
                properties,
                mock(ApplicationEventPublisher.class),
                clock);
        claimers = new ProviderEventClaimers(consumer, notifications, properties);
    }

    /** Claims and handles on threads of its own until {@link #close()}. */
    void start() {
        claimers.start();
    }

    /** Claims and handles one event on the caller's thread; false when this server can claim none. */
    boolean runOnce() {
        return consumer.claimAndHandle();
    }

    @Override
    public void close() {
        claimers.stop();
        consumer.close();
        meters.close();
    }
}
