package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.adapter;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.context.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalMessagePlaces;
import de.tum.cit.aet.hephaestus.mentoring.sessions.ToolDisconnects;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ends in each session what a person wrote over the Slack connection, and each answer or note that can repeat a channel
 * message.
 */
@Component
@ConditionalOnServerRole
@Order(2) // After Reviews, as for the answers from documents.
@RequiredArgsConstructor
class SlackSessionErasure implements ConnectionDataErasure {
    /** As {@link ToolDisconnects} gives a look that began before the erasure committed. */
    private static final Duration OPEN_LOOKS = Duration.ofMinutes(5);

    private final SlackChannelConsentEventRepository consentEvents;
    private final ToolDisconnects mentors;
    private final PersonalMessagePlaces places;
    private final ConversationContextLocks context;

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
        places.erase(new Receiver(workspaceId, ref.connectionId()));
        // Without a team, no message was admitted over this connection.
        String team = ref.providerAccountId();
        if (team != null) mentors.forgetTool(workspaceId, team);
        consentEvents.findFirstActiveTime(workspaceId).ifPresent(since -> mentors.forgetLooks(workspaceId, since));
        return ErasureProgress.DONE;
    }

    /** What a person wrote over a later connection stays. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void repeatOutside(WorkspaceConnectionRef ref, Instant erasedAt) {
        long workspaceId = ref.workspaceId();
        String team = ref.providerAccountId();
        if (team != null) mentors.forgetTool(workspaceId, team, erasedAt);
        // The history of the channel choices stays after a disconnect, so the first read is still known.
        consentEvents
                .findFirstActiveTime(workspaceId)
                .filter(erasedAt::isAfter)
                .ifPresent(since -> mentors.forgetLooks(workspaceId, since, erasedAt.plus(OPEN_LOOKS)));
    }
}
