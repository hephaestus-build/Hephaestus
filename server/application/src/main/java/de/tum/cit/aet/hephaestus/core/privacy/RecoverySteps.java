package de.tum.cit.aet.hephaestus.core.privacy;

import de.tum.cit.aet.hephaestus.core.privacy.PersonDataRecovery.Replay;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredAccounts;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredCollectionErasures;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredDisconnects;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredFeedbackFlags;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredPersonalContextGrants;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredSlackChannelErasures;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredSlackMessageChanges;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredWorkspacePurges;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * The recovery steps for every kind except people. {@link PersonDataRecovery} reapplies people after {@link #reapply}
 * and before {@link #reapplyAccountFacts}.
 */
@Component
@Profile("erasure-recovery")
@ConditionalOnServerRole
@RequiredArgsConstructor
class RecoverySteps {
    private final RestoredDisconnects disconnects;
    private final RestoredWorkspacePurges purges;
    private final RestoredCollectionErasures collections;
    private final RestoredOwnerContent content;
    private final RestoredFeedbackFlags flags;
    private final RestoredSlackChannelErasures slackChannels;
    private final RestoredSlackMessageChanges slackMessages;
    private final RestoredAccounts accounts;
    private final RestoredPersonalContextGrants personalContext;

    /** Main's steps, in their order. Each is idempotent: a target that is gone or already erased does nothing. */
    void reapply(List<Replay> replays, Instant restorePoint) {
        // Whatever the manifest lists: a backup cannot know which grants were revoked after it.
        var _ = personalContext.revokeAllAgain();
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.CONNECTION_ERASED))
            disconnects.disconnectAgain(RecoveryOrder.id(fact, "workspaceId"), RecoveryOrder.id(fact, "connectionId"));
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.WORKSPACE_PURGED))
            purges.purgeAgain(RecoveryOrder.id(fact, "workspaceId"));
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.COLLECTION_ERASED))
            collections.eraseAgain(
                    RecoveryOrder.id(fact, "workspaceId"), RecoveryOrder.id(fact, "connectionId"), (String)
                            Objects.requireNonNull(fact.refs().get("collectionId")));
        content.deleteAgain(RecoveryOrder.messageDeletions(replays), RecoveryOrder.recordDeletions(replays));
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.FEEDBACK_FLAG_WITHDRAWN)) {
            flags.withdrawAgain(RecoveryOrder.id(fact, "workspaceId"), RecoveryOrder.uuid(fact, "flagId"), (Instant)
                    Objects.requireNonNull(fact.refs().get("decidedAt")));
        }
        // Before the people: a departure finds its notes through the submitter, which erasing the
        // account removes.
        content.replayTeamWork(RecoveryOrder.withdrawals(replays), RecoveryOrder.departures(replays));
        content.removeTeamsAgain(RecoveryOrder.teamRemovals(replays), RecoveryOrder.teamMemberRemovals(replays));
        // After the purges: a workspace that the restore does not hold, or that is purged, keeps no course end.
        content.changeCourseEndsAgain(RecoveryOrder.workEndChanges(replays).stream()
                .filter(change -> purges.holds(change.workspaceId()))
                .toList());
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

    /** After the people: a block, a revocation or a withdrawal changes nothing for an account that is gone. */
    void reapplyAccountFacts(List<Replay> replays, Instant restorePoint) {
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.ACCOUNT_SUSPENDED))
            accounts.blockAgain(RecoveryOrder.id(fact, "accountId"));
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.SESSION_REVOKED)) {
            String target = (String) Objects.requireNonNull(fact.refs().get("target"));
            accounts.revokeAgain(
                    RecoveryOrder.id(fact, "accountId"),
                    (Instant) Objects.requireNonNull(fact.refs().get("through")),
                    target,
                    switch (target) {
                        case "SESSION" -> RecoveryOrder.uuid(fact, "sessionId");
                        case "BROWSER_SESSION" -> RecoveryOrder.uuid(fact, "browserSessionId");
                        case "TOKEN" -> RecoveryOrder.uuid(fact, "tokenId");
                        case "MCP_GRANT" -> RecoveryOrder.uuid(fact, "grantId");
                        default -> null;
                    },
                    (UUID) fact.refs().get("keepTokenId"),
                    (UUID) fact.refs().get("keepSessionId"));
        }
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.CONSENT_WITHDRAWN)) {
            Instant recordedAt = fact.recordedAt();
            accounts.withdrawConsentAgain(
                    RecoveryOrder.id(fact, "accountId"), recordedAt == null ? restorePoint : recordedAt);
        }
    }
}
