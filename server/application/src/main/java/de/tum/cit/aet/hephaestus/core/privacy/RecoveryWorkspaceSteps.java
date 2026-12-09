package de.tum.cit.aet.hephaestus.core.privacy;

import de.tum.cit.aet.hephaestus.core.privacy.PersonDataRecovery.Replay;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredMemberships;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredRepositoryRemovals;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredSlackParticipants;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredWorkspacePurges;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * The steps of what a workspace dropped or ended after the recovery point: a Slack participant's opt-out, a removed
 * repository and an ended membership. They run after {@link RecoverySteps#reapply} and before the people. A workspace
 * that the restore lacks, or that is purged, changes nothing.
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

    void reapply(List<Replay> replays, Instant restorePoint) {
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.SLACK_PARTICIPANT_WITHDRAWN)) {
            long workspaceId = RecoveryOrder.id(fact, "workspaceId");
            if (purges.holds(workspaceId))
                participants.withdrawAgain(
                        workspaceId, RecoveryOrder.text(fact, "slackUserId"), RecoveryOrder.instant(fact, "decidedAt"));
        }
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.REPOSITORY_REMOVED)) {
            long workspaceId = RecoveryOrder.id(fact, "workspaceId");
            if (purges.holds(workspaceId)) removeRepository(fact, workspaceId);
        }
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.MEMBERSHIP_ENDED)) {
            // A fact that an earlier release recorded names no one who ended the membership. It replays as a departure
            // only, as it did, because the restore cannot tell whether provider sync may add the person again.
            Object endedBy = fact.refs().get("endedBy");
            long workspaceId = RecoveryOrder.id(fact, "workspaceId");
            if (endedBy == null || !purges.holds(workspaceId)) continue;
            Instant recordedAt = fact.recordedAt();
            memberships.endAgain(
                    workspaceId,
                    RecoveryOrder.id(fact, "accountId"),
                    RestoredMemberships.EndedBy.valueOf((String) endedBy),
                    recordedAt == null ? restorePoint : recordedAt);
        }
    }

    /** By the shape of the references, as {@code PrivacyJournalReferences.validRepositoryRemoval} allows them. */
    private void removeRepository(Replay fact, long workspaceId) {
        if (fact.refs().containsKey("monitorId")) {
            repositories.removeMonitorAgain(workspaceId, RecoveryOrder.id(fact, "monitorId"));
        } else if (fact.refs().containsKey("itemId")) {
            repositories.removeStoppedProjectAgain(workspaceId, RecoveryOrder.id(fact, "repositoryId"), fact.entryId());
        } else {
            repositories.removeKeptWorkAgain(workspaceId, RecoveryOrder.id(fact, "repositoryId"));
        }
    }
}
