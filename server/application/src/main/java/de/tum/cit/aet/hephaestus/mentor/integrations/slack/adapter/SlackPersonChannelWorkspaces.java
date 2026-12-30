package de.tum.cit.aet.hephaestus.mentor.integrations.slack.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.PersonChannelWorkspaces;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** A disconnect deletes the channels but keeps the connection and the consent history, so both still answer. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SlackPersonChannelWorkspaces implements PersonChannelWorkspaces {
    private final MessageHistory history;
    private final SlackChannelConsentEventRepository consentEvents;

    @Override
    public Set<Long> find(PersonScope person) {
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
}
