package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.mockito.Mockito.mock;

import com.sun.management.HotSpotDiagnosticMXBean;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.connections.provider.github.webhook.GitHubSubjectParser;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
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
    private final JdbcTemplate jdbc;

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
        jdbc = context.getBean(JdbcTemplate.class);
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
        // The stop interrupts its claimers after 6 s and gives up after 10 s. What holds it shows only in between.
        try (var diagnosis = new ScheduledThreadPoolExecutor(
                1, Thread.ofPlatform().daemon().name("inbox-close-diagnosis").factory())) {
            diagnosis.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
            var _ = diagnosis.schedule(this::reportSlowStop, 7, TimeUnit.SECONDS);
            claimers.stop();
        }
        consumer.close();
        meters.close();
    }

    /** The threads come first: the database can be what holds the stop. */
    private void reportSlowStop() {
        var log = LoggerFactory.getLogger(getClass());
        log.error("An inbox server does not stop: claimers={}\n{}", claimers.alive(), threadDump());
        try {
            log.error(
                    "The database while the inbox server does not stop:\nleased={}\nsessions={}\nwaiting locks={}",
                    jdbc.queryForList("SELECT id, state, attempt, lease_epoch, leased_until FROM provider_event"
                            + " WHERE state = 'LEASED'"),
                    jdbc.queryForList("SELECT pid, state, wait_event_type, wait_event, pg_blocking_pids(pid)::text"
                            + " AS blocked_by, left(query, 200) AS query FROM pg_stat_activity"
                            + " WHERE datname = current_database() AND state <> 'idle'"),
                    jdbc.queryForList("SELECT pid, locktype, relation::regclass::text AS relation, mode"
                            + " FROM pg_locks WHERE NOT granted"));
        } catch (DataAccessException failure) {
            log.error("The database did not answer for the report of the slow stop", failure);
        }
    }

    /** Every thread with its stack, the virtual ones too, which {@link Thread#getAllStackTraces()} leaves out. */
    private static String threadDump() {
        try {
            Path directory = Files.createTempDirectory("inbox-threads");
            Path file = directory.resolve("threads.txt");
            try {
                ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class)
                        .dumpThreads(file.toString(), HotSpotDiagnosticMXBean.ThreadDumpFormat.TEXT_PLAIN);
                return Files.readString(file);
            } finally {
                Files.deleteIfExists(file);
                Files.delete(directory);
            }
        } catch (IOException e) {
            return "No thread dump: " + e;
        }
    }
}
