package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRequest;
import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.LaneAction;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreScope;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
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
    private final ObjectMapper mapper;
    private final GitProviderRegistry providers;

    @Transactional
    public void reply(long workspaceId, String teamId, String userId, @Nullable Long accountId, SlackNotice notice) {
        String source = teamId + ":" + notice.channelId() + ":" + notice.messageTs();
        enqueue(workspaceId, teamId, userId, accountId, notice, source);
    }

    /**
     * The fixed reply that points to human help. Another notice to the same message does not hold it back. An edit does
     * not repeat it while the outbox keeps the earlier one, unless nothing of that one reached Slack.
     *
     * @param messageTs the message itself, also when {@code notice} answers an edit of it
     */
    @Transactional
    public void reply(long workspaceId, String teamId, String userId, SlackNotice notice, String messageTs) {
        String source = teamId + ":" + notice.channelId() + ":" + messageTs + ":support";
        String key = idempotencyKey(workspaceId, source);
        LaneAction earlier = actions.byKeys(workspaceId, List.of(key)).get(key);
        if (earlier != null && (earlier.state() == ActionState.FAILED || earlier.state() == ActionState.CANCELLED))
            actions.forgetEnded(workspaceId, List.of(key));
        enqueue(workspaceId, teamId, userId, null, notice, source);
    }

    private static String idempotencyKey(long workspaceId, String source) {
        return "slack_notice:" + workspaceId + ":" + source;
    }

    /** @param source what the notice answers. A second notice with the same source is not sent. */
    private void enqueue(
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
        actions.enqueue(new ActionRequest(
                ActionKind.SLACK_NOTICE,
                workspaceId,
                "slack_dm:" + workspaceId + ":" + notice.channelId(),
                idempotencyKey(workspaceId, source),
                DeliveryKeys.key(DeliveryKeys.Kind.NOTIFY, workspaceId, "slack:" + source, notice.channelId()),
                mapper.valueToTree(notice),
                accountId,
                3,
                Instant.now().plus(Duration.ofDays(1)),
                recipient,
                new RestoreScope.SourceTime(
                        Objects.requireNonNullElse(SlackTs.toInstant(notice.messageTs()), Instant.EPOCH))));
    }
}
