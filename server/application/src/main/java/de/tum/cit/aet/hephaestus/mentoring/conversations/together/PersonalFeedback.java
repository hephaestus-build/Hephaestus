package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingWords;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.StoppedFindings;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Loss of a finding, the recipient or the original app message stops a pending delivery. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PersonalFeedback {
    public interface Delivery {
        /** Tells the person in a tool that the app has feedback on this item. The feedback itself stays in the app. */
        void startMessage(long workspace, long account, UUID receipt, long item, Instant at);
    }

    private final Members members;
    private final OwnerScope owners;
    private final PlanEntryRepository entries;
    private final PlanProblemRepository problems;
    private final FindingWords words;
    private final StoppedFindings stopped;

    public boolean hold(long workspace, long account, UUID receipt, Instant at) {
        owners.keepWorkspaceJob(workspace);
        if (!(members.mayServeHeld(
                        new Members.Work(workspace, new Members.People(Set.of(account)), ServingUse.STARTED_REVIEW, at))
                instanceof ServingAnswer.Go)) return false;
        var delivered = entries.holdReceipt(workspace, account, Place.PRIVATE, receipt.toString());
        return !delivered.isEmpty()
                && delivered.stream()
                        .allMatch(entry -> entry.getState() == Entry.State.SAID
                                && !entry.isTookBack()
                                && !entry.isOwes()
                                && stands(workspace, entry));
    }

    /**
     * Whether the Finding that the answer explains still stands, its words may still be read, and no admin turned its
     * Workflow off.
     */
    private boolean stands(long workspace, PlanEntry entry) {
        var version = entry.getFindingVersionId();
        var finding = entry.problemId();
        return version != null
                && problems.newest(workspace, entry.getId().itemId(), List.of(finding)).stream()
                        .anyMatch(newest -> newest.getState() == Problem.State.OPEN)
                && words.of(workspace, List.of(version)).containsKey(version)
                && stopped.among(workspace, List.of(version)).isEmpty();
    }
}
