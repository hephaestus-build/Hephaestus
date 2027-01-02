package de.tum.cit.aet.hephaestus.ai.usage;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The places of the usage ledger of one organization: each workspace, in every state, and then the calls that have no
 * workspace. A job binds one place at a time, so it opens its transactions inside the step.
 */
@Component
@RequiredArgsConstructor
public class LedgerPlaces {
    private final Workspaces workspaces;

    /**
     * A place that fails does not stop the others, and the first failure is thrown after the last place.
     *
     * @param step takes the id of the workspace, or {@code null} for the calls that have none
     */
    public void visit(Consumer<@Nullable Long> step) {
        var failures = new ArrayList<RuntimeException>();
        for (long workspaceId : workspaces.idsOfOrganization())
            attempt(() -> OrganizationJobs.workspace(workspaceId).run(() -> step.accept(workspaceId)), failures);
        attempt(() -> OrganizationJobs.noWorkspace().run(() -> step.accept(null)), failures);
        if (failures.isEmpty()) return;
        var first = failures.getFirst();
        failures.stream().skip(1).forEach(first::addSuppressed);
        throw first;
    }

    private static void attempt(Runnable visit, List<RuntimeException> failures) {
        try {
            visit.run();
        } catch (RuntimeException failure) {
            failures.add(failure);
        }
    }
}
