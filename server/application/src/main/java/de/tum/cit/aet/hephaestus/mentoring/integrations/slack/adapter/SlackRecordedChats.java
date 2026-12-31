package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.mentoring.conversation.spi.RecordedChats;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SlackRecordedChats implements RecordedChats {
    private final MessageHistory history;
    private final SlackChannelConsentEventRepository consentEvents;
    private final SlackThreadRepository threads;

    /** A disconnect deletes the channels but keeps the connection and the consent history, so both still answer. */
    @Override
    public Set<Long> channelWorkspacesOf(PersonScope person) {
        Set<String> teams = person.identities().stream()
                .map(PersonIdentity::teamId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        return history.findWorkspaceIdsByTeam(teams).values().stream()
                .flatMap(List::stream)
                .filter(workspaceId ->
                        consentEvents.findFirstActiveTime(workspaceId).isPresent())
                .collect(Collectors.toSet());
    }

    @Override
    public Set<Long> workspacesOfThreads(Collection<Long> threadIds) {
        return threads.findWorkspacesOf(threadIds.toArray(Long[]::new));
    }

    @Override
    public Set<Long> completeThreads(long workspaceId, Collection<Long> threadIds) {
        return threads.findComplete(workspaceId, threadIds.toArray(Long[]::new));
    }
}
