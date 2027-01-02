package de.tum.cit.aet.hephaestus.plans.steps;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.plans.steps.PlanStepRepository.Changed;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PlanStepExport {
    private final PlanStepRepository changes;
    private final Workspaces workspaces;

    // ExportGenerationWorker binds the owner before this read.
    public List<Step> steps(long accountId) {
        var own = changes.findOwnEverywhere(accountId);
        var named = workspaces.findAll(own.stream().map(Changed::workspaceId).collect(Collectors.toSet()));
        return own.stream()
                .map(change -> new Step(
                        // A change goes with its program, and a program with its workspace, so each one has its
                        // workspace.
                        Objects.requireNonNull(named.get(change.workspaceId())).slug(),
                        change.programId(),
                        change.step(),
                        change.daysLater(),
                        change.leftOut(),
                        change.doneAt()))
                .toList();
    }

    /**
     * One step that the owner changed.
     *
     * @param step the key of the step in the program
     */
    record Step(
            String workspace,
            UUID programId,
            String step,
            int daysLater,
            boolean leftOut,
            @Nullable Instant doneAt) {}
}
