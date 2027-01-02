package de.tum.cit.aet.hephaestus.context.integrations.slack.access.events;

import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelMembers;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.identity.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackChannelEvents;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackPersonErasureService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records a person's Slack consent decision (the write side of {@link SlackParticipantConsentGate}). Keyed by
 * {@code (workspace, slack_user_id)} and member-optional by design: an unlinked user's opt-out is still stored so it
 * applies once they later link.
 *
 * <p>Channel-message controls change ingestion consent only. Research participation belongs to the
 * native-account consent ledger. The opt-out and erasure of collected channel data commit together.
 */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackParticipantConsentService {

    private final SlackParticipantConsentRepository participantConsentRepository;
    private final SlackParticipantConsentGate gate;

    private final PrivacyJournal journal;
    private final SlackChannelEvents channelEvents;
    private final SlackPersonErasureService erasure;
    private final Removals removals;
    private final SlackConversationIdentityResolver identities;
    private final SlackChannelMembers members;

    public SlackParticipantConsentService(
            SlackParticipantConsentRepository participantConsentRepository,
            SlackParticipantConsentGate gate,
            PrivacyJournal journal,
            SlackChannelEvents channelEvents,
            SlackPersonErasureService erasure,
            Removals removals,
            SlackConversationIdentityResolver identities,
            SlackChannelMembers members) {
        this.participantConsentRepository = participantConsentRepository;
        this.gate = gate;
        this.journal = journal;
        this.channelEvents = channelEvents;
        this.erasure = erasure;
        this.removals = removals;
        this.identities = identities;
        this.members = members;
    }

    /**
     * Persist the ingestion-only opt-out of each listed Slack user of one team, made at {@code decidedAt}. This excludes
     * their monitored-channel messages but deliberately does not change research participation. One privacy fact names
     * every Slack user that this action withdrew, so the reply waits for one stored copy, however many users it lists.
     *
     * @param slackUserIds the Slack users in the order that they take their decision locks
     * @return the Slack users whose opt-out this action stored and whose data it erased
     */
    @Transactional
    public List<String> recordChannelMessageOptOut(
            long workspaceId,
            String slackTeamId,
            List<String> slackUserIds,
            @Nullable Long accountId,
            Instant decidedAt) {
        return optOut(workspaceId, slackTeamId, slackUserIds, accountId, decidedAt, null);
    }

    /** Commits the opt-out and queues its confirmation for the provider's short transport acknowledgement. */
    @Transactional
    public void requestChannelMessageOptOut(
            long workspaceId,
            String slackTeamId,
            String slackUserId,
            @Nullable Long accountId,
            Instant decidedAt,
            Consumer<UUID> queueConfirmation) {
        optOut(workspaceId, slackTeamId, List.of(slackUserId), accountId, decidedAt, queueConfirmation);
    }

    private List<String> optOut(
            long workspaceId,
            String slackTeamId,
            List<String> slackUserIds,
            @Nullable Long accountId,
            Instant decidedAt,
            @Nullable Consumer<UUID> queueConfirmation) {
        List<String> withdrawn = new ArrayList<>();
        for (String slackUserId : slackUserIds) {
            boolean recorded = record(workspaceId, slackTeamId, slackUserId, true, decidedAt);
            // An opt-out that is not later than the stored decision stores nothing. Its reply still waits for the fact
            // of the earlier one.
            if (queueConfirmation == null && slackUserId != null && !slackUserId.isBlank()) {
                journal.confirmPending(
                        PrivacyJournalKind.SLACK_PARTICIPANT_WITHDRAWN,
                        Map.of(
                                "workspaceId",
                                workspaceId,
                                "slackTeamId",
                                slackTeamId,
                                "slackUserIds",
                                List.of(slackUserId),
                                "scope",
                                "MONITORED_CHANNELS"));
            }
            if (recorded) withdrawn.add(slackUserId);
        }
        if (withdrawn.isEmpty()) return List.of();

        // After every decision and before the messages, as a handler takes them: the erasure below then finds what an
        // open step stored.
        channelEvents.endWaiting(workspaceId, slackTeamId, withdrawn);
        members.removePeople(workspaceId, slackTeamId, withdrawn);
        for (String slackUserId : withdrawn) {
            // Ingestion may have linked the author's account before it released the consent lock. The erasure follows
            // the account that holds the Slack link, also after a disconnect disabled it.
            Long targetAccount = accountId == null
                    ? identities
                            .resolveLinkHolderAccountId(slackTeamId, slackUserId)
                            .orElse(null)
                    : accountId;
            erasure.erasePerson(workspaceId, slackTeamId, targetAccount, slackUserId);
        }

        Map<String, Object> references = Map.of(
                "workspaceId", workspaceId,
                "slackTeamId", slackTeamId,
                "slackUserIds", List.copyOf(withdrawn),
                "scope", "MONITORED_CHANNELS",
                "decidedAt", decidedAt);
        if (queueConfirmation == null) {
            journal.record(PrivacyJournalKind.SLACK_PARTICIPANT_WITHDRAWN, references);
        } else {
            UUID entryId = UUID.randomUUID();
            journal.recordDeferred(entryId, PrivacyJournalKind.SLACK_PARTICIPANT_WITHDRAWN, references);
            queueConfirmation.accept(entryId);
        }
        return List.copyOf(withdrawn);
    }

    /** @return whether this action stored an opt-in */
    @Transactional
    public boolean recordChannelMessageOptIn(
            long workspaceId, String slackTeamId, String slackUserId, Instant decidedAt) {
        return record(workspaceId, slackTeamId, slackUserId, false, decidedAt);
    }

    /** Whether the stored choice lets this person's channel messages in; no choice lets them in. */
    @Transactional(readOnly = true)
    public boolean channelMessagesAllowed(long workspaceId, String slackTeamId, String slackUserId) {
        return !participantConsentRepository.blocksIngestion(workspaceId, slackTeamId, slackUserId);
    }

    @Transactional(readOnly = true)
    public boolean isCurrentWithdrawal(long workspaceId, String slackTeamId, String userId, Instant decidedAt) {
        return !gate.isErased(slackTeamId, userId)
                && participantConsentRepository
                        .existsByWorkspaceIdAndSlackTeamIdAndSlackUserIdAndDecidedAtAndIngestionOptedOutTrue(
                                workspaceId, slackTeamId, userId, decidedAt);
    }

    private boolean record(long workspaceId, String teamId, String slackUserId, boolean optedOut, Instant decidedAt) {
        if (slackUserId == null || slackUserId.isBlank()) {
            return false;
        }
        // Ingestion takes the same decision lock before it can resolve and write a native identity.
        participantConsentRepository.lockDecision(workspaceId, teamId, slackUserId);
        if (!removals.holdForWrite(List.of(identities.nativeSubject(teamId, slackUserId)))) return false;
        return participantConsentRepository.decide(workspaceId, teamId, slackUserId, optedOut, decidedAt) > 0;
    }
}
