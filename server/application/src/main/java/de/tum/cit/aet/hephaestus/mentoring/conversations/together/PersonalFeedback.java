package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.AssessmentPort;
import java.time.Instant;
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
    private final AssessmentPort assessments;

    public boolean hold(long workspace, long account, UUID receipt, Instant at) {
        owners.keepWorkspaceJob(workspace);
        if (!(members.mayServeHeld(
                        new Members.Work(workspace, new Members.People(Set.of(account)), ServingUse.STARTED_REVIEW, at))
                instanceof ServingAnswer.Go)) return false;
        var delivered = entries.holdReceipt(workspace, account, Place.PRIVATE, receipt.toString());
        return !delivered.isEmpty()
                && delivered.stream()
                        .allMatch(entry -> entry.getState() == Entry.State.SAID
                                && entry.getFindingId() != null
                                && !entry.isTookBack()
                                && !entry.isOwes()
                                && matches(workspace, account, entry));
    }

    private boolean matches(long workspace, long account, PlanEntry entry) {
        return assessments
                .checkOfProblem(workspace, account, entry.problemId())
                .filter(check -> Long.valueOf(entry.getId().itemId()).equals(check.itemId()))
                .stream()
                .flatMap(check -> check.problems().stream())
                .anyMatch(found -> entry.problemId().equals(found.problemId())
                        && found.findingId().equals(entry.getFindingId()));
    }
}
