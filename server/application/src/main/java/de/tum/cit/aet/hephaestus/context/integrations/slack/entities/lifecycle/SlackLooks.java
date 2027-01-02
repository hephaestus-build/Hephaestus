package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle;

import de.tum.cit.aet.hephaestus.context.evidence.ConversationCopies;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Tells the sessions of a workspace what of its Slack they must forget. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class SlackLooks {
    private final SlackChannelConsentEventRepository consentEvents;
    private final ConversationCopies mentors;
    private final SlackMessageRepository messages;

    /** Each thread in which the person wrote, and when they first did. Ask for it before their messages go. */
    public Map<Long, Instant> written(
            long workspaceId, String slackTeamId, @Nullable String slackUserId, @Nullable Long accountId) {
        return messages.findThreadsWrittenIn(workspaceId, slackTeamId, slackUserId, accountId).stream()
                .collect(Collectors.toUnmodifiableMap(
                        SlackMessageRepository.Written::getItemId,
                        thread -> Objects.requireNonNullElse(SlackTs.toInstant(thread.getFirstTs()), Instant.EPOCH)));
    }

    /**
     * Nothing says whose messages a look showed, so this ends what every session wrote since the first active channel. A
     * comment on shared work goes only if its writer had looked at one of these threads.
     */
    public void forgetLooks(long workspaceId, Map<Long, Instant> written) {
        consentEvents
                .findFirstActiveTime(workspaceId)
                .ifPresent(since -> mentors.forgetLooks(workspaceId, since, written));
    }
}
