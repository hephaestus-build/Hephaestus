package de.tum.cit.aet.hephaestus.mentoring.together;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.actions.action.IntegrationActions;
import de.tum.cit.aet.hephaestus.actions.action.IntegrationActions.Source;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingUse;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Loss of a finding, the recipient or the original app message stops a pending delivery. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PersonalFeedback implements IntegrationActions.Authority {
    private final ConnectionClients clients;
    private final Members members;
    private final OwnerScope owners;
    private final PlanEntryRepository entries;
    private final AssessmentPort assessments;

    @Override
    public String name() {
        return IntegrationActions.PERSONAL;
    }

    @Override
    public ConnectionClient client(Principal owner) {
        return clients.open(owner);
    }

    @Override
    public boolean answering(Source source) {
        return false;
    }

    @Override
    public boolean hold(Source source) {
        long workspace = source.owner().workspace();
        Long account = source.targetAccount();
        if (account == null) return false;
        owners.keepWorkspaceJob(workspace);
        if (!(members.mayServeHeld(new Members.Work(
                        workspace,
                        new Members.People(Set.of(account)),
                        ServingUse.STARTED_REVIEW,
                        source.cause().at()))
                instanceof ServingAnswer.Go)) return false;
        var delivered = entries.holdReceipt(workspace, account, Place.PRIVATE, source.decision());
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
