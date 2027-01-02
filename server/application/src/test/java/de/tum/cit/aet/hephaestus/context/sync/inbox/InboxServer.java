package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static org.mockito.Mockito.mock;

import com.sun.management.HotSpotDiagnosticMXBean;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress.GitHubSubjectParser;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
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
 * of the context. The one of these with a state, {@link ProviderEventDispatch}, keeps it for each thread.
 */
final class InboxServer implements AutoCloseable {

    final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    final ProviderEventHandlerResolver resolver;
    /** For the calls that a test makes itself, as one of the claimers of this server. */
    final ProviderEventStore store;

    /** As {@link #store}. The claimers of {@link #start()} get the consumer itself and choose their organizations. */
    final ProviderEventConsumer consumer;

    final ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
    private final ProviderEventClaimers claimers;
    private final JdbcTemplate jdbc;

    InboxServer(
            ApplicationContext context,
            ProviderEventConsumerProperties properties,
            List<ProviderEventProof> proofs,
            EventHandler... handlers) {
        jdbc = context.getBean(JdbcTemplate.class);
        var fixtureSql = context.getBean(FixtureSql.class);
        var clock = context.getBean(Clock.class);
        var subjects = new ProviderEventSubjects(List.of(new GitHubSubjectParser()));
        var mapper = context.getBean(ObjectMapper.class);
        resolver = new ProviderEventHandlerResolver(
                StoredEventHandling.registry(mapper, context.getBean(TransactionTemplate.class), handlers), subjects);
        var notifications = new ProviderEventNotifications(null);
        var target = new ProviderEventStore(
                context.getBean(ProviderEventRepository.class),
                mapper,
                notifications,
                context.getBean(PersonDataCopyFence.class),
                subjects,
                context.getBean(WorkspaceLocks.class),
                context.getBean(InboxOwners.class));
        // The proxy opens the transactions of the store, as in the server.
        var stored = (ProviderEventStore) context.getAutowireCapableBeanFactory()
                .initializeBean(target, "inboxServerStore" + System.identityHashCode(target));
        store = fixtureSql.asCaller(stored);
        var worker = new ProviderEventConsumer(
                stored,
                resolver,
                proofs,
                context.getBean(ProviderEventDispatch.class),
                new ProviderEventErrorHandler(properties, meters, stored, clock, EventTraceContexts.subjects()),
                context.getBean(EventTraceContext.class),
                new ProviderEventMetrics(meters, clock, EventTraceContexts.subjects()),
                notifications,
                properties,
                publisher,
                clock);
        consumer = fixtureSql.asCaller(worker);
        claimers = new ProviderEventClaimers(
                worker, notifications, properties, StoredEventHandling.organizations(fixtureSql.first()));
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
