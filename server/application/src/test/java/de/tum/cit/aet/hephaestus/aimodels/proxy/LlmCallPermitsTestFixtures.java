package de.tum.cit.aet.hephaestus.aimodels.proxy;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPermitRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPermitState;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPoolProperties;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPoolRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

public final class LlmCallPermitsTestFixtures {
    static final LlmCallPoolProperties PROPERTIES =
            new LlmCallPoolProperties(Duration.ofSeconds(20), Duration.ofSeconds(30));
    /** The default of {@code hephaestus.agent.capacity.permit-aging}. */
    public static final Duration PERMIT_AGING = Duration.ofSeconds(30);

    /** A worker of a test looks sooner than {@link LlmCallPermits#RECOVERY_POLL} for a grant that no hint announced. */
    static final Duration RECOVERY_POLL = Duration.ofMillis(100);

    private LlmCallPermitsTestFixtures() {}

    /** A deadline no test reaches, for a call whose test is not about its deadline. */
    static Instant laterThanAnyTest() {
        return Instant.now().plus(Duration.ofHours(1));
    }

    /** The database's time. A pool's pause is stored and read in it, by every worker. */
    static Instant databaseNow(JdbcTemplate jdbc) {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class))
                .toInstant();
    }

    /** No sequence gives this id, so the pool of another test cannot be meant. */
    private static final long NO_POOL = 0;

    /** A model pool with room and no one waiting, for a claim whose test is about something else. */
    public static LlmCallPools idle() {
        var pools = mock(LlmCallPools.class);
        when(pools.poolFor(any(ModelTarget.class))).thenReturn(NO_POOL);
        when(pools.poolFor(any(LlmModelResolver.ConnectionRef.class))).thenReturn(NO_POOL);
        when(pools.poolLabel(anyLong())).thenReturn("test-pool");
        when(pools.measurementRoom(anyInt(), any())).thenCallRealMethod();
        when(pools.admissionSpacing()).thenReturn(PERMIT_AGING);
        return pools;
    }

    /** The model pools as the admission of reviews reads them, over the context's database. */
    public static LlmCallPools pools(ApplicationContext context) {
        return new LlmCallPools(
                context.getBean(LlmCallPoolRepository.class),
                context.getBean(LlmCallPermitRepository.class),
                context.getBean(LlmModelResolver.class),
                PROPERTIES,
                PERMIT_AGING);
    }

    /**
     * Permits that admit each call at once, for a test whose subject is not the pool. A provider's refusal slows nothing
     * down, because the pool that it would teach is gone.
     */
    static LlmCallPermits admitting() {
        return admitting(new LlmPoolLearning(
                mock(LlmCallPoolRepository.class),
                mock(LlmCallPermitRepository.class),
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                PROPERTIES,
                new LlmPoolMeters(new SimpleMeterRegistry())));
    }

    /** The same, except that a provider's refusal pauses the pool of an instance's model as long as the provider asks. */
    static LlmCallPermits admittingUntilRefused(LlmCallPoolRepository pools) {
        return admitting(permits(pools).learning());
    }

    private static LlmCallPermits admitting(LlmPoolLearning learning) {
        var permits = mock(LlmCallPermits.class);
        when(permits.learning()).thenReturn(learning);
        when(permits.acquire(anyLong(), any(), any(), any(), any())).thenAnswer(call -> permit());
        when(permits.beforeRetry(any(), any(), any())).thenReturn(true);
        return permits;
    }

    /** The permit of one call that a pool admitted. No database holds its row. */
    static LlmCallPermits.Permit permit() {
        return Objects.requireNonNull(permits(poolWithRoom())
                .acquire(
                        NO_POOL,
                        AgentRunBand.INTERACTIVE,
                        new LlmCallPermits.Caller(null, UUID.randomUUID(), 1, null, null),
                        () -> false,
                        null));
    }

    /** A shared pool that no database holds, without a budget or a maximum. */
    public static LlmCallPoolRepository poolWithRoom() {
        // Null is no budget and no maximum, while a mock would answer zero.
        var pool = mock(LlmCallPoolRepository.Admission.class, call -> switch (call.getMethod()
                .getName()) {
            case "getSlug" -> "test-pool";
            case "getLearnedLimit" -> 1;
            default -> call.getMethod().getReturnType().isPrimitive() ? RETURNS_DEFAULTS.answer(call) : null;
        });
        var pools = mock(LlmCallPoolRepository.class);
        when(pools.lockAdmission(anyLong())).thenReturn(Optional.of(pool));
        return pools;
    }

    /** The real permits over {@code pools}, which grant each request in its first round. */
    private static LlmCallPermits permits(LlmCallPoolRepository pools) {
        var rows = mock(LlmCallPermitRepository.class);
        var noCalls = mock(LlmCallPermitRepository.Rates.class);
        when(rows.rates(anyLong())).thenReturn(noCalls);
        when(rows.grantRound(anyLong(), any(), anyLong(), anyLong())).thenReturn(1);
        when(rows.findQueued(any(), any()))
                .thenAnswer(call -> call.<Collection<UUID>>getArgument(1).stream()
                        .map(Granted::new)
                        .toList());
        return new LlmCallPermits(
                pools,
                rows,
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                // No permit of a test lapses: nothing renews them.
                new LlmCallPoolProperties(Duration.ofHours(1), Duration.ofSeconds(30)),
                PERMIT_AGING,
                RECOVERY_POLL,
                "test-worker",
                new SimpleMeterRegistry(),
                mock(LlmCallPools.class),
                null);
    }

    private record Granted(UUID id) implements LlmCallPermitRepository.Queued {
        @Override
        public UUID getId() {
            return id;
        }

        @Override
        public LlmCallPermitState getState() {
            return LlmCallPermitState.ACTIVE;
        }
    }

    public static LlmCallPermits worker(ApplicationContext context, String workerId) {
        return new LlmCallPermits(
                context.getBean(LlmCallPoolRepository.class),
                context.getBean(LlmCallPermitRepository.class),
                context.getBean(TransactionTemplate.class),
                PROPERTIES,
                PERMIT_AGING,
                RECOVERY_POLL,
                workerId,
                new SimpleMeterRegistry(),
                context.getBean(LlmModelResolver.class));
    }
}
