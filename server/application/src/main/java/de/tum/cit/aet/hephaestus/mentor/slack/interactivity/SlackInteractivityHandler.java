package de.tum.cit.aet.hephaestus.mentor.slack.interactivity;

import static com.slack.api.model.block.Blocks.section;
import static com.slack.api.model.block.composition.BlockCompositions.markdownText;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.connections.inbox.EventArrival;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventAdmission;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.mentor.slack.channel.SlackConsentBlocks;
import de.tum.cit.aet.hephaestus.mentor.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentor.slack.conversation.SlackConversationPosts;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackConversationService;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackParticipantConsentService;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackInteractiveReplyAdapter;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService.EphemeralMessage;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService.Reader;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.mentor.slack.onboarding.SlackAppHomeService;
import de.tum.cit.aet.hephaestus.platform.events.ContentFree;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * Handles a click on a button of Hephaestus in Slack. What the person decided commits with the row of the click, before
 * Slack has its answer, so a withdrawal counts even if the process dies right after. The row keeps no content and names
 * no person. What Hephaestus then sends to Slack starts after the commit on its own thread, because Slack waits three
 * seconds for the answer and its own API can take longer.
 */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackInteractivityHandler implements ProviderEventAdmission<JsonNode> {

    /** The {@code action_id} of the turn-off button on Slack notes that the retired weekly digest posted. */
    static final String RETIRED_WEEKLY_DIGEST_TURN_OFF = "weekly_digest_turn_off";

    /** The answer to a press on that button: the digest has ended, so there is nothing to turn off. */
    static final String WEEKLY_DIGEST_ENDED = "The weekly digest has ended, so there is nothing to turn off."
            + " Your feedback stays on each item and on your practice page.";

    private static final EventTypeKey CLICK = new EventTypeKey(IntegrationKind.SLACK, "block_actions");

    /** Slack does not repeat a click that failed, so a click waits longer for a lock than a message. */
    private static final Duration LOCK_WAIT = Duration.ofMillis(500);

    private static final Logger log = LoggerFactory.getLogger(SlackInteractivityHandler.class);

    private final ExecutorService followUpExecutor;

    private final SlackConversationIdentityResolver identityResolver;
    private final SlackAppHomeService appHomeService;
    private final SlackParticipantConsentService participantConsentService;
    private final PrivacyJournal journal;
    private final PersonDataCopyFence copyFence;
    private final ApplicationEventPublisher events;
    private final SlackInteractiveReplyAdapter messageService;
    private final SlackConversationService conversationService;

    @Autowired
    public SlackInteractivityHandler(
            SlackConversationIdentityResolver identityResolver,
            SlackAppHomeService appHomeService,
            SlackParticipantConsentService participantConsentService,
            PrivacyJournal journal,
            PersonDataCopyFence copyFence,
            ApplicationEventPublisher events,
            SlackInteractiveReplyAdapter messageService,
            SlackConversationService conversationService) {
        this(
                identityResolver,
                appHomeService,
                participantConsentService,
                journal,
                copyFence,
                events,
                messageService,
                conversationService,
                Executors.newVirtualThreadPerTaskExecutor());
    }

    SlackInteractivityHandler(
            SlackConversationIdentityResolver identityResolver,
            SlackAppHomeService appHomeService,
            SlackParticipantConsentService participantConsentService,
            PrivacyJournal journal,
            PersonDataCopyFence copyFence,
            ApplicationEventPublisher events,
            SlackInteractiveReplyAdapter messageService,
            SlackConversationService conversationService,
            ExecutorService followUpExecutor) {
        this.identityResolver = identityResolver;
        this.appHomeService = appHomeService;
        this.participantConsentService = participantConsentService;
        this.journal = journal;
        this.copyFence = copyFence;
        this.events = events;
        this.messageService = messageService;
        this.conversationService = conversationService;
        this.followUpExecutor = followUpExecutor;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    public Optional<EventTypeKey> onlyEvent() {
        return Optional.of(CLICK);
    }

    @Override
    public Class<JsonNode> payloadType() {
        return JsonNode.class;
    }

    @Override
    public Duration lockWait() {
        return LOCK_WAIT;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Answer receive(JsonNode payload, EventArrival event) {
        long workspaceId = event.workspaceId();
        String teamId = payload.path("team").path("id").asString("");
        String slackUserId = payload.path("user").path("id").asString("");
        String channelId = payload.path("channel").path("id").asString("");

        for (JsonNode action : payload.path("actions")) {
            String actionId = action.path("action_id").asString("");
            // Slack dates each action. The date orders a consent choice against a later one that Slack delivered first.
            Instant decidedAt = Objects.requireNonNullElse(
                    SlackTs.toInstant(action.path("action_ts").asString("")), event.receivedAt());
            switch (actionId) {
                case SlackAppHomeService.ACTION_CHANNEL_MESSAGES_OPT_OUT ->
                    handleChannelMessageOptOut(
                            workspaceId,
                            teamId,
                            slackUserId,
                            channelId,
                            decidedAt,
                            payload.path("view").path("hash").asString(null));
                case SlackAppHomeService.ACTION_CHANNEL_MESSAGES_OPT_IN ->
                    handleChannelMessageOptIn(workspaceId, teamId, slackUserId, decidedAt);
                case SlackConsentBlocks.ACTION_PARTICIPANT_OPT_OUT ->
                    handleChannelMessageOptOut(workspaceId, teamId, slackUserId, channelId, decidedAt, null);
                case SlackConversationPosts.FEEDBACK_ACTION ->
                    conversationService.handleFeedback(
                            teamId, channelId, slackUserId, action.path("value").asString(""));
                case RETIRED_WEEKLY_DIGEST_TURN_OFF -> answerWeeklyDigestEnded(workspaceId, slackUserId, channelId);
                default -> log.debug("slack.interactivity: unhandled action_id {}", actionId);
            }
        }
        return new Answer.Handled(Map.of(), false);
    }

    private void handleChannelMessageOptOut(
            long workspaceId,
            String teamId,
            String slackUserId,
            String channelId,
            Instant decidedAt,
            @Nullable String homeViewHash) {
        Long memberId = identityResolver
                .resolveAccountId(workspaceId, teamId, slackUserId)
                .orElse(null);
        participantConsentService.requestChannelMessageOptOut(
                workspaceId,
                teamId,
                slackUserId,
                memberId,
                decidedAt,
                fact -> events.publishEvent(new OptOutConfirmation(
                        fact,
                        workspaceId,
                        memberId,
                        identityResolver.nativeSubject(teamId, slackUserId),
                        channelId,
                        decidedAt,
                        homeViewHash)));
    }

    /** Slack acknowledges transport after the local commit. This publication confirms consent after the bucket copy. */
    public record OptOutConfirmation(
            UUID fact,
            long workspaceId,
            @Nullable Long accountId,
            @ContentFree PersonIdentity subjectIdentity,
            @ContentFree String channelId,
            Instant decidedAt,
            @ContentFree @Nullable String homeViewHash) {}

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void onOptOutConfirmation(OptOutConfirmation event) {
        journal.confirmStored(event.fact());
        var subject = event.subjectIdentity();
        String teamId = subject.providerTeamId();
        String userId = subject.subject();
        BooleanSupplier eligible = () ->
                participantConsentService.isCurrentWithdrawal(event.workspaceId(), teamId, userId, event.decidedAt());
        var capture = copyFence.capture();
        try (capture) {
            confirmSlackOptOut(event, teamId, userId, eligible);
        }
    }

    private void confirmSlackOptOut(OptOutConfirmation event, String teamId, String userId, BooleanSupplier eligible) {
        if (!event.channelId().isBlank()) {
            try {
                messageService.sendEphemeralForTeam(
                        event.workspaceId(),
                        teamId,
                        new Reader(event.channelId(), userId),
                        new EphemeralMessage(
                                SlackConsentBlocks.optOutConfirmation(), SlackConsentBlocks.confirmationText()),
                        ConnectionPurpose.CONSENT_WITHDRAWAL,
                        eligible);
            } catch (SlackSendException failure) {
                log.debug("Slack opt-out confirmation was unavailable: {}", failure.slackError());
            }
        }
        String homeViewHash = event.homeViewHash();
        if (homeViewHash != null && !homeViewHash.isBlank()) {
            try {
                appHomeService.publishHome(
                        event.workspaceId(),
                        teamId,
                        userId,
                        homeViewHash,
                        ConnectionPurpose.CONSENT_WITHDRAWAL,
                        eligible);
            } catch (SlackSendException failure) {
                log.debug("Slack opt-out App Home refresh was unavailable: {}", failure.slackError());
            }
        }
    }

    /** Tells only the person who pressed an old digest note's turn-off button that the digest has ended. */
    private void answerWeeklyDigestEnded(long workspaceId, String slackUserId, String channelId) {
        if (channelId.isBlank()) {
            // Slack cannot post an ephemeral message without a channel.
            log.debug("slack.interactivity: weekly digest ended answer could not be shown: no channel");
            return;
        }
        afterCommit(() -> {
            try {
                messageService.sendEphemeralForWorkspace(
                        workspaceId,
                        channelId,
                        slackUserId,
                        List.of(section(s -> s.text(markdownText(WEEKLY_DIGEST_ENDED)))),
                        WEEKLY_DIGEST_ENDED);
            } catch (SlackSendException e) {
                log.debug("slack.interactivity: weekly digest ended answer failed: {}", e.slackError());
            }
        });
    }

    private void handleChannelMessageOptIn(long workspaceId, String teamId, String slackUserId, Instant decidedAt) {
        participantConsentService.recordChannelMessageOptIn(workspaceId, teamId, slackUserId, decidedAt);
        afterCommit(() -> refreshHomeBestEffort(teamId, slackUserId));
    }

    private void afterCommit(Runnable followUp) {
        TransactionCallbacks.afterCommit(() -> followUpExecutor.execute(followUp));
    }

    /** Drain in-flight Slack follow-ups (ephemeral confirmations, App Home refreshes) on shutdown. */
    @PreDestroy
    void shutdown() {
        followUpExecutor.shutdown();
        try {
            if (!followUpExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                followUpExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            followUpExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private void refreshHomeBestEffort(String teamId, String slackUserId) {
        try {
            appHomeService.onHomeOpened(teamId, slackUserId);
        } catch (SlackSendException e) {
            log.debug(
                    "slack.interactivity: app home refresh failed for user {} in team {}: {}",
                    slackUserId,
                    teamId,
                    e.slackError());
        }
    }
}
