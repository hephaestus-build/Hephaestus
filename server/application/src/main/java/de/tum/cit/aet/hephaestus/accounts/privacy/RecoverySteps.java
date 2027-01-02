package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRecovery.Replay;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredAccounts;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredCollectionErasures;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredDisconnects;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredNotificationPreferences;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredSessionDeletions;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredSlackChannelErasures;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredSlackMessageChanges;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredWorkspacePurges;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.LongConsumer;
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
    private final RestoredSessionDeletions sessions;
    private final RestoredSlackChannelErasures slackChannels;
    private final RestoredSlackMessageChanges slackMessages;
    private final RestoredAccounts accounts;
    private final RestoredNotificationPreferences notifications;
    private final RecoveryPeople people;

    /** Reads the identities that the facts about accounts name, and refuses a malformed one before the first step. */
    RecoveryPeople.Reach reach(List<Replay> replays) {
        return people.reach(replays);
    }

    private static void inWorkspace(Replay fact, LongConsumer action) {
        long workspaceId = RecoveryOrder.id(fact, "workspaceId");
        OrganizationJobs.workspace(workspaceId).run(() -> action.accept(workspaceId));
    }

    /** Main's steps, in their order. Each is idempotent: a target that is gone or already erased does nothing. */
    void reapply(List<Replay> replays, Instant restorePoint) {
        slackMessages.stopDirectMessages();
        for (var fact : RecoveryOrder.connectionEnds(replays))
            inWorkspace(
                    fact,
                    workspaceId -> disconnects.endAgain(
                            workspaceId,
                            RecoveryOrder.id(fact, "connectionId"),
                            RecoveryOrder.instant(fact, "eraseAfter"),
                            Boolean.TRUE.equals(fact.refs().get("providerResourceCleanupOwed"))));
        for (var fact : RecoveryOrder.connectionsKept(replays))
            inWorkspace(
                    fact, workspaceId -> disconnects.keepAgain(workspaceId, RecoveryOrder.id(fact, "connectionId")));
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.CONNECTION_ERASED))
            inWorkspace(
                    fact,
                    workspaceId -> disconnects.disconnectAgain(
                            workspaceId,
                            RecoveryOrder.id(fact, "connectionId"),
                            Objects.requireNonNullElse(fact.recordedAt(), restorePoint)));
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.WORKSPACE_PURGED))
            inWorkspace(fact, workspaceId -> purges.purgeAgain(workspaceId));
        // The purge itself, not a new request: a request would wait for restored work that nothing ends any more.
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.WORKSPACE_DELETION_REQUESTED))
            inWorkspace(fact, workspaceId -> purges.purgeAgain(workspaceId));
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.COLLECTION_ERASED))
            inWorkspace(
                    fact,
                    workspaceId -> collections.eraseAgain(workspaceId, RecoveryOrder.id(fact, "connectionId"), (String)
                            Objects.requireNonNull(fact.refs().get("collectionId"))));
        content.deleteAgain(RecoveryOrder.recordDeletions(replays));
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.SLACK_CHANNEL_ERASED)) {
            Instant erasedAt = Objects.requireNonNullElse((Instant) fact.refs().get("erasedAt"), restorePoint);
            inWorkspace(
                    fact,
                    workspaceId -> slackChannels.eraseAgain(
                            workspaceId,
                            (String) Objects.requireNonNull(fact.refs().get("channelId")),
                            erasedAt,
                            Objects.requireNonNullElse((Instant) fact.refs().get("copiesErasedThrough"), erasedAt),
                            (Boolean) fact.refs().get("collected")));
        }
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.CONVERSATION_DELETED))
            inWorkspace(
                    fact,
                    workspaceId -> sessions.deleteAgain(
                            workspaceId,
                            RecoveryOrder.id(fact, "accountId"),
                            RecoveryOrder.text(fact, "conversation"),
                            (String) fact.refs().get("message"),
                            RecoveryOrder.instant(fact, "through")));
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.SLACK_MESSAGE_CHANGED)) {
            inWorkspace(fact, workspaceId -> {
                if (fact.refs().containsKey("messageId")) {
                    boolean deleted = "DELETED".equals(fact.refs().get("change"));
                    if (fact.refs().containsKey("message"))
                        slackMessages.eraseAgain(
                                workspaceId,
                                RecoveryOrder.text(fact, "slackTeamId"),
                                RecoveryOrder.text(fact, "channelId"),
                                RecoveryOrder.text(fact, "message"),
                                deleted);
                    else slackMessages.eraseAgain(workspaceId, RecoveryOrder.id(fact, "messageId"), deleted);
                    if (fact.refs().containsKey("itemId"))
                        slackMessages.forgetThreadAgain(
                                workspaceId,
                                RecoveryOrder.id(fact, "itemId"),
                                RecoveryOrder.instant(fact, "postedAt"),
                                RecoveryOrder.instant(fact, "copiesErasedThrough"));
                } else
                    slackMessages.forgetAgain(
                            workspaceId,
                            RecoveryOrder.text(fact, "slackTeamId"),
                            RecoveryOrder.text(fact, "channelId"),
                            RecoveryOrder.text(fact, "message"),
                            RecoveryOrder.instant(fact, "through"));
            });
        }
    }

    /** Whether anybody can sign in after the recovery: it turns off a deleted login provider, also the last one. */
    boolean hasSignInProvider() {
        return accounts.hasSignInProvider();
    }

    /** After the people: a block, a revocation, a withdrawal or an AI choice changes nothing for an account that is gone. */
    void reapplyAccountFacts(List<Replay> replays, Instant restorePoint, RecoveryPeople.Reach reach) {
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.ACCOUNT_SUSPENDED))
            for (long accountId : reach.accountsOrNew(fact)) accounts.blockAgain(accountId);
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.CONNECTION_ALERTS_CHANGED))
            for (long accountId : reach.accountsOrNew(fact))
                notifications.restoreConnectionAlerts(
                        accountId,
                        Boolean.TRUE.equals(fact.refs().get("enabled")),
                        RecoveryOrder.instant(fact, "decidedAt"));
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
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.LOGIN_PROVIDER_DELETED)) {
            Instant recordedAt = fact.recordedAt();
            accounts.turnOffLoginProviderAgain(
                    RecoveryOrder.id(fact, "loginProviderId"),
                    recordedAt == null || recordedAt.isBefore(restorePoint) ? restorePoint : recordedAt);
        }
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.CONSENT_WITHDRAWN)) {
            Instant recordedAt = fact.recordedAt();
            accounts.withdrawConsentAgain(
                    RecoveryOrder.id(fact, "accountId"), recordedAt == null ? restorePoint : recordedAt);
        }
        // Whatever the manifest lists: a backup cannot know which confirmations were withdrawn after it.
        accounts.withdrawPersonalAiScopes();
        for (var fact : RecoveryOrder.aiChoicesNewestFirst(replays))
            accounts.narrowAiChoiceAgain(
                    RecoveryOrder.id(fact, "accountId"),
                    reach.accountsOrNew(fact),
                    RecoveryOrder.text(fact, "choice"),
                    RecoveryOrder.instant(fact, "decidedAt"),
                    (String) fact.refs().get("wording"));
    }
}
