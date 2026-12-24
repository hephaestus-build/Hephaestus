package de.tum.cit.aet.hephaestus.aimodels.proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPermit;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPermitRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPool;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPoolProperties;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPoolRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestReporter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.support.TransactionTemplate;

class LlmCallPermitCrashIntegrationTest extends BaseIntegrationTest {
    private static final LlmCallPoolProperties PROPERTIES =
            new LlmCallPoolProperties(Duration.ofSeconds(8), Duration.ofSeconds(30));

    @Autowired
    private LlmCallPoolRepository pools;

    @Autowired
    private LlmCallPermitRepository rows;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    /**
     * A lost database connection hangs on its socket and raises no error, and the worker's other tasks that read the
     * database hang beside it. The worker must still cut its call before the lease ends. The fake call here ends on the
     * permit's signal; {@code LlmProxyIntegrationTest} proves that the real transports end on it.
     *
     * <p>A killed process leaves the same state, a row that nobody renews: the grant holds no database session.
     */
    @Test
    void shouldCloseAPartitionedWorkersTransportBeforeItsLeaseExpires(TestReporter reporter) throws Exception {
        var pool = new LlmCallPool();
        pool.setSlug("partition-" + UUID.randomUUID());
        pool.setDisplayName("Partition recovery");
        pool.setMaxConcurrentCalls(1);
        long poolId = pools.save(pool).getId();
        var meters = new SimpleMeterRegistry();
        var survivor = new LlmCallPermits(
                pools,
                rows,
                transactions,
                PROPERTIES,
                LlmCallPermitsTestFixtures.PERMIT_AGING,
                LlmCallPermitsTestFixtures.RECOVERY_POLL,
                "survivor-" + UUID.randomUUID(),
                meters,
                mock(LlmModelResolver.class));
        var postgres = PostgreSQLTestContainer.getInstance();
        try (var provider = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
                var database = new DatabaseRelay(postgres.getHost(), postgres.getFirstMappedPort());
                var worker = new PartitionedWorker(new DriverManagerDataSource(
                        postgres.getJdbcUrl()
                                .replaceFirst(
                                        "//[^/]+/",
                                        "//" + InetAddress.getLoopbackAddress().getHostAddress() + ":" + database.port()
                                                + "/"),
                        postgres.getUsername(),
                        postgres.getPassword()))) {
            provider.setSoTimeout(30_000);
            var call = worker.call(poolId, provider.getLocalPort());
            try (Socket upstream = provider.accept()) {
                upstream.setSoTimeout(30_000);
                assertThat(upstream.getInputStream().read()).isEqualTo((int) 'P');
                Instant firstRenewal = renewedAt(poolId);
                await().atMost(PROPERTIES.renewEvery().plusSeconds(5)).untilAsserted(() -> {
                    assertThat(call).isNotDone();
                    assertThat(renewedAt(poolId)).isAfter(firstRenewal);
                });
                database.blackHole();
                upstream.getInputStream().readAllBytes();
                // A renewal that was on its way when the database went silent has landed long before this.
                Instant lastRenewal = renewedAt(poolId);
                Duration closedAfter = Duration.between(lastRenewal, databaseNow());
                assertThat(closedAfter).isLessThan(PROPERTIES.permitLease());
                assertThat(rows.countActive(poolId)).isEqualTo(1);
                survivor.start();
                try (var replacement = Objects.requireNonNull(survivor.acquire(
                        poolId,
                        AgentRunBand.BATCH,
                        new LlmCallPermits.Caller(2L, UUID.randomUUID(), 0, null, null),
                        () -> false,
                        Instant.now().plus(PROPERTIES.permitLease()).plusSeconds(3)))) {
                    Duration reclaimedAfter = Duration.between(lastRenewal, databaseNow());
                    assertThat(reclaimedAfter).isGreaterThanOrEqualTo(PROPERTIES.permitLease());
                    assertThat(reclaimedAfter)
                            .isLessThan(PROPERTIES.permitLease().plusSeconds(3));
                    assertThat(replacement.isRevoked()).isFalse();
                    assertThat(rows.countActive(poolId)).isEqualTo(1);
                    assertThat(rows.rates(poolId).getRequests()).isEqualTo(2);
                    assertThat(meters.get(AgentMetrics.LLM_POOL_PERMITS_EXPIRED)
                                    .tag("pool", pool.getSlug())
                                    .counter()
                                    .count())
                            .isEqualTo(1);
                    reporter.publishEntry("transportClosedAfterMs", Long.toString(closedAfter.toMillis()));
                    reporter.publishEntry("reclaimedAfterMs", Long.toString(reclaimedAfter.toMillis()));
                }
            } finally {
                survivor.stop();
            }
        }
    }

    private Instant databaseNow() {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class))
                .toInstant();
    }

    private Instant renewedAt(long poolId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT renewed_at FROM llm_call_permit WHERE pool_id=? AND state='ACTIVE'",
                        Timestamp.class,
                        poolId))
                .toInstant();
    }

    /** A TCP relay to the database that can stop passing bytes while it keeps every socket open, as a lost route does. */
    private static final class DatabaseRelay implements AutoCloseable {
        private final ServerSocket listener = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
        private volatile boolean blackHole;

        DatabaseRelay(String host, int port) throws IOException {
            Thread.ofVirtual().name("database-relay").start(() -> {
                try {
                    while (true) {
                        Socket client = listener.accept();
                        sockets.add(client);
                        if (blackHole) continue;
                        Socket server = new Socket(host, port);
                        sockets.add(server);
                        pump(client, server);
                        pump(server, client);
                    }
                } catch (IOException closed) {
                    // The test ended.
                }
            });
        }

        int port() {
            return listener.getLocalPort();
        }

        void blackHole() {
            blackHole = true;
        }

        private void pump(Socket from, Socket to) {
            Thread.ofVirtual().name("database-relay-pump").start(() -> {
                byte[] buffer = new byte[8192];
                try {
                    for (int read = from.getInputStream().read(buffer);
                            read != -1;
                            read = from.getInputStream().read(buffer)) {
                        if (blackHole) continue;
                        to.getOutputStream().write(buffer, 0, read);
                        to.getOutputStream().flush();
                    }
                } catch (IOException closed) {
                    // The test ended.
                }
            });
        }

        @Override
        public void close() throws IOException {
            listener.close();
            for (Socket socket : sockets) socket.close();
        }
    }

    /** Another server: the production repositories, admission and renewal on a database connection of its own. */
    private static final class PartitionedWorker implements AutoCloseable {
        private final LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        private final LlmCallPermits permits;

        PartitionedWorker(DataSource source) {
            factory.setDataSource(source);
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            factory.setManagedTypes(
                    PersistenceManagedTypes.of(LlmCallPool.class.getName(), LlmCallPermit.class.getName()));
            factory.afterPropertiesSet();
            var entityManagerFactory = Objects.requireNonNull(factory.getObject());
            var repositories = new JpaRepositoryFactory(
                    SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory));
            permits = new LlmCallPermits(
                    repositories.getRepository(LlmCallPoolRepository.class),
                    repositories.getRepository(LlmCallPermitRepository.class),
                    new TransactionTemplate(new JpaTransactionManager(entityManagerFactory)),
                    PROPERTIES,
                    LlmCallPermitsTestFixtures.PERMIT_AGING,
                    LlmCallPermitsTestFixtures.RECOVERY_POLL,
                    "partitioned-" + UUID.randomUUID(),
                    new SimpleMeterRegistry(),
                    mock(LlmModelResolver.class));
            permits.start();
        }

        /** Holds one grant and one call to the provider, until the permit's signal ends the call. */
        CompletableFuture<Void> call(long poolId, int providerPort) {
            return CompletableFuture.runAsync(
                    () -> {
                        try (var permit = Objects.requireNonNull(permits.acquire(
                                        poolId,
                                        AgentRunBand.BATCH,
                                        new LlmCallPermits.Caller(1L, UUID.randomUUID(), 0, null, null),
                                        () -> false,
                                        Instant.now().plusSeconds(60)));
                                var call = new Socket(InetAddress.getLoopbackAddress(), providerPort)) {
                            // The proxy ends its exchange on this signal.
                            var _ = permit.revoked()
                                    .doOnSuccess(revoked -> closeQuietly(call))
                                    .subscribe();
                            call.getOutputStream()
                                    .write("POST /fake-provider HTTP/1.1\r\n\r\n".getBytes(StandardCharsets.UTF_8));
                            call.getOutputStream().flush();
                            // The fake provider answers nothing, so this ends only with the call.
                            assertThat(call.getInputStream().read()).isEqualTo(-1);
                        } catch (IOException ended) {
                            // The permit's revocation closed the call.
                        }
                    },
                    Thread::startVirtualThread);
        }

        @Override
        public void close() {
            try {
                permits.stop();
            } finally {
                factory.destroy();
            }
        }

        private static void closeQuietly(Socket call) {
            try {
                call.close();
            } catch (IOException ignored) {
                // Nothing is left to close.
            }
        }
    }
}
