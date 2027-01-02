package de.tum.cit.aet.hephaestus.ai.usage;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.transaction.support.TransactionTemplate;

/** Runs a step of a test as a caller of the usage ledger does: in one workspace or in none. */
public final class LedgerCaller {
    private LedgerCaller() {}

    public static <T> T in(@Nullable Long workspaceId, Supplier<T> step) {
        var place = workspaceId == null ? OrganizationJobs.noWorkspace() : OrganizationJobs.workspace(workspaceId);
        return place.call(step::get);
    }

    /** The step runs in one transaction. */
    public static <T> T in(@Nullable Long workspaceId, TransactionTemplate transactions, Supplier<T> step) {
        return in(workspaceId, () -> Objects.requireNonNull(transactions.execute(status -> step.get())));
    }

    /** Stores each call in its own workspace, or in none. */
    public static void save(LlmUsageEventRepository ledger, LlmUsageEvent... calls) {
        for (var call : calls) in(call.getWorkspaceId(), () -> ledger.saveAndFlush(call));
    }

    /** The ids of those calls that this workspace still has, or that exist without one. */
    public static List<UUID> stored(LlmUsageEventRepository ledger, @Nullable Long workspaceId, UUID... calls) {
        return in(
                workspaceId,
                () -> ledger.findAllById(List.of(calls)).stream()
                        .map(LlmUsageEvent::getId)
                        .toList());
    }
}
