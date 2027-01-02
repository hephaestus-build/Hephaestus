package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.context.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.evidence.ConversationCopies;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ends in each session what a person wrote over the Slack connection, and each answer or note that can repeat a channel
 * message. A comment on shared work goes if its writer had looked at one of the threads of the connection.
 */
@Component
@ConditionalOnServerRole
@Order(2) // After Reviews, as for the answers from documents.
@RequiredArgsConstructor
class SlackSessionErasure implements ConnectionDataErasure {
    /** As the conversations give a look that began before the erasure committed. */
    private static final Duration OPEN_LOOKS = Duration.ofMinutes(5);

    private final SlackChannelConsentEventRepository consentEvents;
    private final ConversationCopies conversations;
    private final ConversationContextLocks context;
    private final ItemIndexService items;

    @Override
    public boolean covers(IntegrationKind kind) {
        return IntegrationKind.SLACK.equals(kind);
    }

    @Override
    public Rows rows() {
        return Rows.DERIVED;
    }

    @Override
    public Set<Erased> erases(IntegrationKind kind) {
        return Set.of(Erased.DIRECT_MESSAGES);
    }

    @Override
    public Set<Kept> keeps(IntegrationKind kind) {
        return Set.of();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ErasureProgress erase(WorkspaceConnectionRef ref) {
        long workspaceId = ref.workspaceId();
        context.requireExcluded(workspaceId);
        // Without a team, no message was admitted over this connection.
        conversations.forgetTool(workspaceId, ref.connectionId(), ref.providerAccountId());
        consentEvents
                .findFirstActiveTime(workspaceId)
                .ifPresent(since -> conversations.forgetLooks(workspaceId, since, threads(ref, since)));
        return ErasureProgress.DONE;
    }

    /** What a person wrote over a later connection stays. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void repeatOutside(WorkspaceConnectionRef ref, Instant erasedAt) {
        long workspaceId = ref.workspaceId();
        String team = ref.providerAccountId();
        if (team != null) conversations.forgetTool(workspaceId, team, erasedAt);
        // The history of the channel choices stays after a disconnect, so the first read is still known.
        consentEvents
                .findFirstActiveTime(workspaceId)
                .filter(erasedAt::isAfter)
                .ifPresent(since ->
                        conversations.forgetLooks(workspaceId, since, erasedAt.plus(OPEN_LOOKS), threads(ref, since)));
    }

    /** No session could look at a thread before the first channel was active. */
    private Map<Long, Instant> threads(WorkspaceConnectionRef ref, Instant since) {
        return items.imports(ref).stream().distinct().collect(Collectors.toUnmodifiableMap(item -> item, _ -> since));
    }
}
