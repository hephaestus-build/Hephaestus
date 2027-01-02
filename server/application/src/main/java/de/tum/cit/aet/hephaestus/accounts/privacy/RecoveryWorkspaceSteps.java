package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRecovery.Replay;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredMemberships;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredNamespaceErasures;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredRepositoryRemovals;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredSlackParticipants;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredWorkspacePurges;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * The steps of what a workspace dropped or ended after the recovery point: a Slack participant's opt-out, a removed
 * repository and an ended membership. They run after {@link RecoverySteps#reapply} and before the people. A workspace
 * that the restore lacks, or that is purged, changes nothing. Only {@link #reapplyNamespaces} runs after the people, and
 * it concerns purged workspaces.
 */
@Component
@Profile("erasure-recovery")
@ConditionalOnServerRole
@RequiredArgsConstructor
class RecoveryWorkspaceSteps {
    private final RestoredWorkspacePurges purges;
    private final RestoredSlackParticipants participants;
    private final RestoredRepositoryRemovals repositories;
    private final RestoredMemberships memberships;
    private final RestoredNamespaceErasures namespaces;

    /** @return the count of stopped GitLab projects that recovery could not stop again, for an operator to stop by hand */
    int reapply(List<Replay> replays, Instant restorePoint) {
        memberships.forgetJoinLinks();
        int skippedStops = 0;
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.SLACK_PARTICIPANT_WITHDRAWN)) {
            long workspaceId = RecoveryOrder.id(fact, "workspaceId");
            if (!purges.holds(workspaceId)) continue;
            for (String slackUserId : RecoveryOrder.slackUserIds(fact))
                OrganizationJobs.workspace(workspaceId)
                        .run(() -> participants.withdrawAgain(
                                workspaceId,
                                RecoveryOrder.text(fact, "slackTeamId"),
                                slackUserId,
                                RecoveryOrder.instant(fact, "decidedAt")));
        }
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.REPOSITORY_REMOVED)) {
            long workspaceId = RecoveryOrder.id(fact, "workspaceId");
            if (purges.holds(workspaceId)
                    && !OrganizationJobs.workspace(workspaceId).call(() -> removeRepository(fact, workspaceId)))
                skippedStops++;
        }
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.MEMBERSHIP_ENDED)) {
            String endedBy = RecoveryOrder.text(fact, "endedBy");
            long workspaceId = RecoveryOrder.id(fact, "workspaceId");
            if (!purges.holds(workspaceId)) continue;
            Instant recordedAt = fact.recordedAt();
            OrganizationJobs.workspace(workspaceId)
                    .run(() -> memberships.endAgain(
                            workspaceId,
                            RecoveryOrder.id(fact, "accountId"),
                            RestoredMemberships.EndedBy.valueOf(endedBy),
                            recordedAt == null ? restorePoint : recordedAt));
        }
        return skippedStops;
    }

    void reapplyNamespaces(List<Replay> replays) {
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.NAMESPACE_ERASED))
            OrganizationJobs.workspace(RecoveryOrder.id(fact, "workspaceId"))
                    .run(() -> namespaces.eraseAgain(
                            RecoveryOrder.id(fact, "workspaceId"), RecoveryOrder.connectionIds(fact)));
    }

    /**
     * By the shape of the references, as {@code PrivacyJournalReferences.validRepositoryRemoval} allows them.
     *
     * @return {@code false} only for a stopped project that recovery cannot stop again
     */
    private boolean removeRepository(Replay fact, long workspaceId) {
        Instant copiesErasedThrough = (Instant) fact.refs().get("copiesErasedThrough");
        if (fact.refs().containsKey("monitorId")) {
            repositories.removeMonitorAgain(workspaceId, RecoveryOrder.id(fact, "monitorId"), copiesErasedThrough);
        } else if (fact.refs().containsKey("itemId")) {
            return repositories.removeStoppedProjectAgain(
                    workspaceId,
                    RecoveryOrder.id(fact, "repositoryId"),
                    RecoveryOrder.id(fact, "itemId"),
                    fact.refs().containsKey("nativeId") ? RecoveryOrder.id(fact, "nativeId") : null,
                    fact.refs().containsKey("connectionId") ? RecoveryOrder.id(fact, "connectionId") : null,
                    copiesErasedThrough);
        } else {
            repositories.removeKeptWorkAgain(workspaceId, RecoveryOrder.id(fact, "repositoryId"));
        }
        return true;
    }
}
