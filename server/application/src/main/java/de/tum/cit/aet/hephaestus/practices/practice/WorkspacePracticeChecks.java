package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.catalog.PracticeReleaseService;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.PracticeReleaseProposalDTO;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeChecks;
import de.tum.cit.aet.hephaestus.practices.practice.feedbackmode.FeedbackModeRollupService;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class WorkspacePracticeChecks implements PracticeChecks {
    private final ReviewPracticeQueries practices;
    private final PracticeReleaseService releases;
    private final FeedbackModeRollupService feedbackModes;

    @Override
    public boolean hasPractices(long workspaceId) {
        return !practices.inUse(workspaceId).isEmpty();
    }

    @Override
    public SendingModes sendingModes(long workspaceId) {
        var modes = feedbackModes.rollup(workspaceId);
        return new SendingModes(
                modes.automatic() + modes.automaticWorkCopyOff() > 0, modes.onRequest() > 0, modes.automatic() > 0);
    }

    @Override
    public OverviewPracticeUpdates practiceUpdates(WorkspaceContext workspace) {
        var pending = releases.list(workspace, false).stream()
                .filter(PracticeReleaseProposalDTO::pending)
                .toList();
        return new OverviewPracticeUpdates(
                pending.size(),
                pending.size() == 1 ? pending.getFirst().current().name() : null);
    }
}
