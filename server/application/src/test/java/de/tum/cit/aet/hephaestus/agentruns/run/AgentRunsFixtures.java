package de.tum.cit.aet.hephaestus.agentruns.run;

import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.AuthorityGenerations;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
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
                rowsOf(beans.getBean(AgentRunRepository.class), beans.getBean(JdbcTemplate.class), own),
                beans.getBean(TransactionTemplate.class),
                beans.getBeanProvider(AgentRunHandler.class).orderedStream().toList(),
                beans.getBean(MeterRegistry.class),
                beans.getBean(AgentRunTiming.class));
    }

    /** The rows as a reaper reads them, without the runs that are not {@code own}. */
    static AgentRunRepository rowsOf(AgentRunRepository runs, JdbcTemplate jdbc, Predicate<AgentRunRef> own) {
        AgentRunRepository rows = mock(AgentRunRepository.class, delegatesTo(runs));
        doAnswer(call -> onlyOf(
                        own,
                        jdbc,
                        call.getArgument(1),
                        skipped -> runs.findExpired(call.getArgument(0), skipped, call.getArgument(2))))
                .when(rows)
                .findExpired(anyString(), any(), any());
        doAnswer(call -> onlyOf(
                        own,
                        jdbc,
                        call.getArgument(1),
                        skipped -> runs.findOverdueQueued(call.getArgument(0), skipped, call.getArgument(2))))
                .when(rows)
                .findOverdueQueued(anyString(), any(), any());
        return rows;
    }

    /** The next row of an own run, once {@code next} has passed over the runs of others, or nothing. */
    private static Optional<AgentRunRepository.ExpiredRow> onlyOf(
            Predicate<AgentRunRef> own,
            JdbcTemplate jdbc,
            Collection<UUID> failed,
            Function<Collection<UUID>, Optional<AgentRunRepository.ExpiredRow>> next) {
        Set<UUID> skipped = new HashSet<>(failed);
        jdbc
                .query(
                        "SELECT id, COALESCE(workspace_id, 0) FROM agent_run WHERE state <> 'ENDED'",
                        (row, number) ->
                                new AgentRunRef(Objects.requireNonNull(row.getObject(1, UUID.class)), row.getLong(2)))
                .stream()
                .filter(own.negate())
                .map(AgentRunRef::id)
                .forEach(skipped::add);
        Optional<AgentRunRepository.ExpiredRow> row = next.apply(skipped);
        // A test beside this one can add a run after the read above.
        while (row.isPresent()
                && !own.test(new AgentRunRef(row.get().getId(), row.get().getWorkspaceId()))) {
            skipped.add(row.get().getId());
            row = next.apply(skipped);
        }
        return row;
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
