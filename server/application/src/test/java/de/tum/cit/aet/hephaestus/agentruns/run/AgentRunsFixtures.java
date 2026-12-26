package de.tum.cit.aet.hephaestus.agentruns.run;

import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.AuthorityGenerations;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Parts of the agent runs that a test builds for itself, on the real run rows. */
public final class AgentRunsFixtures {
    private AgentRunsFixtures() {}

    /**
     * The reaper of one run. The reaper of the instance also takes back the expired runs of the tests beside this one,
     * and some of them expire a lease on purpose.
     */
    public static AgentRunReaper reaperOf(ApplicationContext beans, UUID run) {
        return reaperOf(beans, row -> row.id().equals(run));
    }

    /** The reaper of the runs of one workspace. */
    public static AgentRunReaper reaperOf(ApplicationContext beans, long workspaceId) {
        return reaperOf(beans, row -> row.workspaceId() == workspaceId);
    }

    private static AgentRunReaper reaperOf(ApplicationContext beans, Predicate<AgentRunRef> own) {
        return new AgentRunReaper(
                rowsOf(beans.getBean(AgentRunRepository.class), beans.getBean(PlatformTransactionManager.class), own),
                beans.getBean(TransactionTemplate.class),
                beans.getBeanProvider(AgentRunHandler.class).orderedStream().toList(),
                beans.getBean(MeterRegistry.class),
                beans.getBean(AgentRunTiming.class));
    }

    /** The rows as a reaper reads them, without the runs that are not {@code own}. */
    static AgentRunRepository rowsOf(
            AgentRunRepository runs, PlatformTransactionManager manager, Predicate<AgentRunRef> own) {
        AgentRunRepository rows = mock(AgentRunRepository.class, delegatesTo(runs));
        doAnswer(call -> onlyOf(
                        own,
                        manager,
                        call.getArgument(1),
                        offset -> runs.findExpired(call.getArgument(0), offset, call.getArgument(2))))
                .when(rows)
                .findExpired(anyString(), anyInt(), any());
        doAnswer(call -> onlyOf(
                        own,
                        manager,
                        call.getArgument(1),
                        offset -> runs.findOverdueQueued(call.getArgument(0), offset, call.getArgument(2))))
                .when(rows)
                .findOverdueQueued(anyString(), anyInt(), any());
        return rows;
    }

    /**
     * The own row behind {@code unwritten} other own rows, or nothing. One snapshot serves the whole search: a row that a
     * test beside this one takes back would move the rows behind it, and the search would step over an own one.
     */
    private static Optional<AgentRunRepository.ExpiredRow> onlyOf(
            Predicate<AgentRunRef> own,
            PlatformTransactionManager manager,
            int unwritten,
            IntFunction<Optional<AgentRunRepository.ExpiredRow>> at) {
        var snapshot = new TransactionTemplate(manager);
        snapshot.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        snapshot.setReadOnly(true);
        return Objects.requireNonNull(snapshot.execute(status -> {
            int passed = 0;
            for (int offset = 0; ; offset++) {
                var row = at.apply(offset);
                if (row.isEmpty()) return row;
                if (own.test(new AgentRunRef(row.get().getId(), row.get().getWorkspaceId())) && passed++ == unwritten)
                    return row;
            }
        }));
    }

    /** Without the installation-wide cap of one turn that the test profile sets. */
    public static AgentRuns withoutTurnCap(ApplicationContext beans) {
        return new AgentRuns(
                beans.getBean(AgentRunRepository.class),
                withoutTurnCap(beans.getBean(AgentRuns.class).capacity()),
                new SimpleMeterRegistry(),
                beans.getBean(AuthorityGenerations.class),
                beans.getBean(Members.class),
                beans.getBean(AgentRunTiming.class),
                List.of());
    }

    static AgentCapacityProperties withoutTurnCap(AgentCapacityProperties capacity) {
        return new AgentCapacityProperties(
                capacity.leaseTtl(),
                capacity.turnLeaseTtl(),
                null,
                capacity.leaseRenewal(),
                capacity.reviewRetries(),
                capacity.bandAging(),
                capacity.permitAging(),
                capacity.sandboxStart(),
                capacity.sandboxIdle(),
                capacity.conversationSandboxIdle(),
                capacity.modelOutageWindow());
    }
}
