package de.tum.cit.aet.hephaestus.plans.privacy;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.plans.participants.MentoringPlanPersonMilestoneRepository;
import de.tum.cit.aet.hephaestus.plans.participants.MentoringPlanPersonMilestoneRepository.Changed;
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
public class MentoringPlanExportAdapter {
    private final MentoringPlanPersonMilestoneRepository changes;
    private final Workspaces workspaces;

    // ExportGenerationWorker binds the owner before this read.
    public List<Milestone> milestones(long accountId) {
        var own = changes.findOwnEverywhere(accountId);
        var named = workspaces.findAll(own.stream().map(Changed::workspaceId).collect(Collectors.toSet()));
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

    /**
     * One milestone that the owner changed.
     *
     * @param milestone the key of the milestone in the plan
     */
    public record Milestone(
            String workspace,
            UUID planId,
            String milestone,
            int daysLater,
            boolean leftOut,
            @Nullable Instant doneAt) {}
}
