package de.tum.cit.aet.hephaestus.mentor.plan;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMentoringPlanExport;
import de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanPersonMilestoneRepository.Changed;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentoringPlanExportAdapter implements AccountMentoringPlanExport {
    private final MentoringPlanPersonMilestoneRepository changes;
    private final WorkspaceSummaryQuery workspaces;

    // ExportGenerationWorker binds the owner before this read.
    @Override
    public List<Milestone> milestones(long accountId) {
        var own = changes.findOwnEverywhere(accountId);
        var named =
                workspaces.findAllByIds(own.stream().map(Changed::workspaceId).collect(Collectors.toSet()));
        return own.stream()
                .map(change -> new Milestone(
                        // A change goes with its plan, and a plan with its workspace, so each one has its workspace.
                        Objects.requireNonNull(named.get(change.workspaceId())).slug(),
                        change.planId(),
                        change.milestone(),
                        change.daysLater(),
                        change.leftOut(),
                        change.doneAt()))
                .toList();
    }
}
