package de.tum.cit.aet.hephaestus.context.integrations.slack.commands.conversation;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionRequest;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionRevisions;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionState;
import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreScope;
import de.tum.cit.aet.hephaestus.context.commands.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.context.commands.spi.SendPermission;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.identity.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Set;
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
    private final MessageTeams teams;
    private final List<SendPermission> permissions;

    @Transactional
    public void reply(long workspaceId, String teamId, String userId, @Nullable Long accountId, SlackNotice notice) {
        String source = teamId + ":" + notice.channelId() + ":" + notice.messageTs();
        actions.enqueue(request(workspaceId, teamId, userId, accountId, notice, source));
    }

    static String lane(long workspaceId, String channel) {
        return "slack_dm:" + workspaceId + ":" + channel;
    }

    /**
     * The fixed reply that points to human help. Another notice to the same message does not hold it back. An edit does
     * not repeat it while the outbox keeps the earlier one, unless that one failed or was cancelled. The repeated reply
     * looks for the earlier one in Slack first. No switch of Mentoring stops it.
     *
     * @param messageTs the message itself, also when {@code notice} answers an edit of it
     */
    @Transactional
    public void reply(long workspaceId, String teamId, String userId, SlackNotice notice, String messageTs) {
        String source = teamId + ":" + notice.channelId() + ":" + messageTs + ":support";
        revisions.enqueueAgain(
                request(
                        workspaceId,
                        teamId,
                        userId,
                        null,
                        notice.answering(messageTs).sentAlways(),
                        source),
                Duration.ZERO,
                Set.of(ActionState.FAILED, ActionState.CANCELLED));
    }

    /**
     * The notice that says how to link an account. It says the same to every message, so a person gets it once on the
     * UTC day of the message, unless the earlier one failed.
     *
     * @return whether it goes out
     */
    @Transactional
    public boolean howToLink(long workspaceId, String teamId, String userId, SlackNotice notice) {
        var day = LocalDate.ofInstant(
                Objects.requireNonNullElse(SlackTs.toInstant(notice.messageTs()), Instant.EPOCH), ZoneOffset.UTC);
        String source = teamId + ":" + notice.channelId() + ":link:" + day;
        return revisions
                .enqueueAgain(
                        request(workspaceId, teamId, userId, null, notice, source),
                        Duration.ZERO,
                        Set.of(ActionState.FAILED, ActionState.CANCELLED))
                .isPresent();
    }

    private SlackNotice.@Nullable Permit permit(long workspaceId) {
        return teams.findActive(workspaceId)
                .map(team -> team.connection().connectionId())
                .map(connection -> {
                    var answer = SendPermission.ask(
                            permissions, new SendPermission.Message(workspaceId, connection, true, false));
                    return new SlackNotice.Permit(connection, answer.off() == null ? answer.timesOff() : null);
                })
                .orElse(null);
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
                providers.resolveServerId("SLACK", SlackConversationIdentityResolver.SLACK_SERVER_URL), userId, teamId);
        return new ActionRequest(
                SlackMessageAdapter.NOTICE,
                workspaceId,
                lane(workspaceId, notice.channelId()),
                "slack_notice:" + workspaceId + ":" + source,
                DeliveryKeys.key(DeliveryKeys.Kind.NOTIFY, workspaceId, "slack:" + source, notice.channelId()),
                mapper.valueToTree(notice.always() ? notice : notice.permitted(permit(workspaceId))),
                accountId,
                3,
                Instant.now().plus(Duration.ofDays(1)),
                recipient,
                new RestoreScope.SourceTime(
                        Objects.requireNonNullElse(SlackTs.toInstant(notice.messageTs()), Instant.EPOCH)));
    }
}
