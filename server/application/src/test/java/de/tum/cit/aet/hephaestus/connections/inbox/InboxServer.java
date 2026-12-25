package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.connections.provider.github.webhook.GitHubSubjectParser;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.List;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * One of several handler registries on the test database, in the place of a server. It has its own handlers, handler
 * slots, claimers and meters, so two of them can know different routes. They share the process, PostgreSQL and the beans
 * of the context.
 */
final class InboxServer implements AutoCloseable {

    final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    final ProviderEventHandlerResolver resolver;
    final ProviderEventStore store;
    final ProviderEventConsumer consumer;
    private final ProviderEventClaimers claimers;

    /** A server that claims the events of the whole instance. Its test runs alone. */
    InboxServer(
            ApplicationContext context,
            ProviderEventConsumerProperties properties,
            List<ProviderEventInterceptor> interceptors,
            ProviderEventHandler<?>... handlers) {
        this(
                context,
                context.getBean(ProviderEventRepository.class),
                context.getBean(PersonDataCopyFence.class),
                properties,
                interceptors,
                handlers);
    }

    /** A server that claims only the events of the test. */
    InboxServer(
            ApplicationContext context,
            OwnInbox own,
            ProviderEventConsumerProperties properties,
            List<ProviderEventInterceptor> interceptors,
            ProviderEventHandler<?>... handlers) {
        this(context, own.events(), own.copyFence(), properties, interceptors, handlers);
    }

    private InboxServer(
            ApplicationContext context,
            ProviderEventRepository events,
            PersonDataCopyFence copyFence,
            ProviderEventConsumerProperties properties,
            List<ProviderEventInterceptor> interceptors,
            ProviderEventHandler<?>... handlers) {
        var clock = context.getBean(Clock.class);
        var subjects = new ProviderEventSubjects(List.of(new GitHubSubjectParser()));
        resolver = new ProviderEventHandlerResolver(new ProviderEventHandlerRegistry(List.of(handlers)), subjects);
        var notifications = new ProviderEventNotifications(null);
        var target = new ProviderEventStore(
                events,
                context.getBean(ObjectMapper.class),
                notifications,
                copyFence,
                subjects,
                context.getBean(WorkspaceLocks.class));
        // The proxy opens the transactions of the store, as in the server.
        store = (ProviderEventStore) context.getAutowireCapableBeanFactory()
                .initializeBean(target, "inboxServerStore" + System.identityHashCode(target));
        consumer = new ProviderEventConsumer(
                store,
                resolver,
                interceptors,
                new ProviderEventDispatch(
                        store,
                        context.getBean(TransactionTemplate.class),
                        context.getBean(ObjectMapper.class),
                        context.getBean(ProviderEventConsumerProperties.class)),
                new ProviderEventErrorHandler(properties, meters, store, clock),
                context.getBean(EventTraceContext.class),
                new ProviderEventMetrics(meters, clock),
                mock(ProcessedEventListener.class),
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
