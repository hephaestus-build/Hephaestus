package de.tum.cit.aet.hephaestus.core.privacy;

import de.tum.cit.aet.hephaestus.core.privacy.PersonDataRecovery.Replay;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredCollectionErasures;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredDisconnects;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredSlackChannelErasures;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredSlackMessageChanges;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredWorkspacePurges;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** The recovery steps for every kind except people, which {@link PersonDataRecovery} reapplies last. */
@Component
@Profile("erasure-recovery")
@ConditionalOnServerRole
@RequiredArgsConstructor
class RecoverySteps {
    private final RestoredDisconnects disconnects;
    private final RestoredWorkspacePurges purges;
    private final RestoredCollectionErasures collections;
    private final RestoredOwnerContent content;
    private final RestoredSlackChannelErasures slackChannels;
    private final RestoredSlackMessageChanges slackMessages;

    /** Main's steps, in their order. Each is idempotent: a target that is gone or already erased does nothing. */
    void reapply(List<Replay> replays, Instant restorePoint) {
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.CONNECTION_ERASED))
            disconnects.disconnectAgain(RecoveryOrder.id(fact, "workspaceId"), RecoveryOrder.id(fact, "connectionId"));
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.WORKSPACE_PURGED))
            purges.purgeAgain(RecoveryOrder.id(fact, "workspaceId"));
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.COLLECTION_ERASED))
            collections.eraseAgain(
                    RecoveryOrder.id(fact, "workspaceId"), RecoveryOrder.id(fact, "connectionId"), (String)
                            Objects.requireNonNull(fact.refs().get("collectionId")));
        content.deleteAgain(RecoveryOrder.messageDeletions(replays), RecoveryOrder.recordDeletions(replays));
        // Before the people: a departure finds its notes through the submitter, which erasing the account removes.
        content.replayTeamWork(RecoveryOrder.withdrawals(replays), RecoveryOrder.departures(replays));
        content.removeTeamsAgain(RecoveryOrder.teamRemovals(replays), RecoveryOrder.teamMemberRemovals(replays));
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.SLACK_CHANNEL_ERASED)) {
            Instant erasedAt = Objects.requireNonNullElse((Instant) fact.refs().get("erasedAt"), restorePoint);
            slackChannels.eraseAgain(
                    RecoveryOrder.id(fact, "workspaceId"),
                    (String) Objects.requireNonNull(fact.refs().get("channelId")),
                    erasedAt,
                    Objects.requireNonNullElse((Instant) fact.refs().get("copiesErasedThrough"), erasedAt),
                    (Boolean) fact.refs().get("collected"));
        }
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.SLACK_MESSAGE_CHANGED))
            slackMessages.eraseAgain(
                    RecoveryOrder.id(fact, "workspaceId"),
                    RecoveryOrder.id(fact, "messageId"),
                    "DELETED".equals(fact.refs().get("change")));
    }
}
