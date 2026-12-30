package de.tum.cit.aet.hephaestus.mentor.integrations.slack.conversation;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.actions.action.ActionRequest;
import de.tum.cit.aet.hephaestus.actions.action.ActionRevisions;
import de.tum.cit.aet.hephaestus.actions.action.ActionState;
import de.tum.cit.aet.hephaestus.actions.action.AgentActions;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.actions.action.RestoreScope;
import de.tum.cit.aet.hephaestus.actions.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** Durable DM notices that have no conversation entry, such as an admission refusal or an account-link request. */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
public class SlackNoticeActions {
    private final AgentActions actions;
    private final ActionRevisions revisions;
    private final ObjectMapper mapper;
    private final GitProviderRegistry providers;

    @Transactional
    public void reply(long workspaceId, String teamId, String userId, @Nullable Long accountId, SlackNotice notice) {
        String source = teamId + ":" + notice.channelId() + ":" + notice.messageTs();
        var mentor = notice.mentor();
        if (mentor != null) source += ":mentor:" + mentor.account() + ":" + mentor.key();
        actions.enqueue(request(workspaceId, teamId, userId, accountId, notice, source));
    }

    /** The key keeps its original owner across a verified claim. The subject follows the claim. */
    public @Nullable Long mentorSubject(long workspaceId, UUID action) {
        return actions.subjectAccount(workspaceId, action).orElse(null);
    }

    @Transactional
    public @Nullable Long withdrawMentor(
            long workspaceId, String team, String channel, String ts, @Nullable Long linked) {
        String prefix = "slack_notice:" + workspaceId + ":" + team + ":" + channel + ":" + ts + ":mentor:";
        var action = actions.newestWithKeyPrefix(workspaceId, prefix);
        if (action.isEmpty()) return linked;
        var subject = mentorSubject(workspaceId, action.orElseThrow().id());
        if (subject == null || (linked != null && !linked.equals(subject))) return null;
        actions.withdrawWithKeyPrefix(workspaceId, prefix);
        return subject;
    }

    /**
     * The fixed reply that points to human help. Another notice to the same message does not hold it back. An edit does
     * not repeat it while the outbox keeps the earlier one, unless that one failed or was cancelled. The repeated reply
     * looks for the earlier one in Slack first.
     *
     * @param messageTs the message itself, also when {@code notice} answers an edit of it
     */
    @Transactional
    public void reply(long workspaceId, String teamId, String userId, SlackNotice notice, String messageTs) {
        String source = teamId + ":" + notice.channelId() + ":" + messageTs + ":support";
        revisions.enqueueAgain(
                request(workspaceId, teamId, userId, null, notice.answering(messageTs), source),
                Duration.ZERO,
                Set.of(ActionState.FAILED, ActionState.CANCELLED));
    }

    /** @param source what the notice answers. A second notice with the same source is not sent. */
    private ActionRequest request(
            long workspaceId,
            String teamId,
            String userId,
            @Nullable Long accountId,
            SlackNotice notice,
            String source) {
        var recipient = new PersonIdentity(
                providers.resolveProviderId("SLACK", SlackConversationIdentityResolver.SLACK_SERVER_URL),
                userId,
                teamId);
        return new ActionRequest(
                SlackMessageAdapter.NOTICE,
                workspaceId,
                "slack_dm:" + workspaceId + ":" + notice.channelId(),
                "slack_notice:" + workspaceId + ":" + source,
                DeliveryKeys.key(DeliveryKeys.Kind.NOTIFY, workspaceId, "slack:" + source, notice.channelId()),
                mapper.valueToTree(notice),
                accountId,
                3,
                Instant.now().plus(Duration.ofDays(1)),
                recipient,
                new RestoreScope.SourceTime(
                        Objects.requireNonNullElse(SlackTs.toInstant(notice.messageTs()), Instant.EPOCH)));
    }
}
