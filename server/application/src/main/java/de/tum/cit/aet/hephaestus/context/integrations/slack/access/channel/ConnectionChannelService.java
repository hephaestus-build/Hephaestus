package de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.SyncConnections.Source;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.AvailableChannelsDTO.AvailableChannelDTO;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.ConnectionChannelDetailDTO.ChannelEndingDTO;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.IncludeChannelsRequestDTO.ChannelToIncludeDTO;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.IncludedChannelsDTO.IncludedChannelDTO;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * What one Slack connection includes. It opens no transaction, because a change asks Slack first.
 * {@link SlackChannelConsentService} owns the changes. An ended channel keeps its row for the history of its consent, and
 * is not included.
 */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
public class ConnectionChannelService {
    private final SyncConnections connections;
    private final SlackChannelConsentService consent;
    private final SlackMessageService messages;
    private final SlackMonitoredChannelRepository channels;

    public ConnectionChannelListDTO list(long workspaceId, long connectionId) {
        var source = source(workspaceId, connectionId);
        return new ConnectionChannelListDTO(
                channels.findByWorkspaceIdAndConsentStateNot(workspaceId, ConsentState.REVOKED).stream()
                        .filter(channel -> belongsTo(source, channel))
                        .map(channel -> ConnectionChannelDTO.from(channel, source))
                        .sorted(Comparator.comparing(ConnectionChannelDTO::name, String.CASE_INSENSITIVE_ORDER))
                        .toList());
    }

    public ConnectionChannelDetailDTO one(long workspaceId, long connectionId, String nativeId) {
        var source = source(workspaceId, connectionId);
        return new ConnectionChannelDetailDTO(
                ConnectionChannelDTO.from(requireIncluded(source, nativeId), source),
                new ChannelEndingDTO(
                        List.of("slack.thread"),
                        List.of("The messages stay in Slack.", "The history of the consent for this channel stays.")));
    }

    public AvailableChannelsDTO available(long workspaceId, long connectionId, @Nullable String query) {
        requireActive(workspaceId, connectionId);
        var words = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        var included = channels.findByWorkspaceIdAndConsentStateNot(workspaceId, ConsentState.REVOKED).stream()
                .map(SlackMonitoredChannel::getSlackChannelId)
                .collect(Collectors.toSet());
        return new AvailableChannelsDTO(messages.listConversations(workspaceId).stream()
                .filter(channel -> !channel.archived() && !included.contains(channel.channelId()))
                .filter(channel ->
                        channel.channelName().toLowerCase(Locale.ROOT).contains(words))
                .map(channel ->
                        new AvailableChannelDTO(channel.channelId(), channel.channelName(), channel.privateChannel()))
                .sorted(Comparator.comparing(AvailableChannelDTO::name, String.CASE_INSENSITIVE_ORDER))
                .toList());
    }

    public IncludedChannelsDTO include(long workspaceId, long connectionId, List<ChannelToIncludeDTO> wanted) {
        var source = requireActive(workspaceId, connectionId);
        return new IncludedChannelsDTO(wanted.stream()
                .map(channel -> include(source, channel.nativeId()))
                .toList());
    }

    private IncludedChannelDTO include(Source source, String nativeId) {
        try {
            consent.register(source.workspaceId(), nativeId, null, EventSteps.untracked());
        } catch (EntityNotFoundException notOfThisConnection) {
            return refused(nativeId);
        }
        return findIncluded(source, nativeId)
                .map(channel -> new IncludedChannelDTO(nativeId, ConnectionChannelDTO.from(channel, source), null))
                // Another admin can have ended it since.
                .orElseGet(() -> refused(nativeId));
    }

    private static IncludedChannelDTO refused(String nativeId) {
        return new IncludedChannelDTO(
                nativeId,
                null,
                "This channel cannot be included now. If another Slack workspace read it before, end it there first.");
    }

    public ConnectionChannelDTO update(
            long workspaceId,
            long connectionId,
            String nativeId,
            ConnectionChannelConsentTarget target,
            @Nullable String reason) {
        var source = requireActive(workspaceId, connectionId);
        requireIncluded(source, nativeId);
        consent.transition(workspaceId, nativeId, target.state(), reason);
        return ConnectionChannelDTO.from(requireIncluded(source, nativeId), source);
    }

    /** One channel that is not included refuses the request, so that no channel gets a notice that the admin did not see. */
    public ConnectionChannelListDTO postReadersNotice(long workspaceId, long connectionId, List<String> nativeIds) {
        var source = requireActive(workspaceId, connectionId);
        nativeIds.forEach(nativeId -> requireIncluded(source, nativeId));
        consent.postReadersNotice(workspaceId, nativeIds);
        return new ConnectionChannelListDTO(nativeIds.stream()
                .distinct()
                .map(nativeId -> ConnectionChannelDTO.from(requireIncluded(source, nativeId), source))
                .toList());
    }

    /** An ended channel is answered like the first time. One that was never included is not found. */
    public void end(long workspaceId, long connectionId, String nativeId, String version) {
        var source = requireActive(workspaceId, connectionId);
        if (find(source, nativeId).isEmpty()) throw notFound(nativeId);
        consent.end(workspaceId, nativeId, version);
    }

    public List<SlackChannelConsentEventDTO> consentEvents(long workspaceId, long connectionId, String nativeId) {
        return find(source(workspaceId, connectionId), nativeId)
                .map(channel -> consent.listConsentEvents(workspaceId, nativeId))
                .orElseThrow(() -> notFound(nativeId));
    }

    /** Refuses a connection of another workspace or another tool as unknown. */
    public void requireSlackConnection(long workspaceId, long connectionId) {
        source(workspaceId, connectionId);
    }

    private Source source(long workspaceId, long connectionId) {
        return connections
                .findForSync(workspaceId, connectionId)
                .filter(source -> source.kind().equals(IntegrationKind.SLACK))
                .orElseThrow(() -> new EntityNotFoundException("Slack connection", connectionId));
    }

    private static boolean isActive(Source source) {
        return source.state() == ConnectionState.ACTIVE;
    }

    private Source requireActive(long workspaceId, long connectionId) {
        var source = source(workspaceId, connectionId);
        if (!isActive(source)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "This Slack connection is not active. Connect Slack again.");
        }
        return source;
    }

    /**
     * An old import can name no connection. The active connection of its team shows it, because only an end there lets an
     * admin include the channel again.
     */
    private static boolean belongsTo(Source source, SlackMonitoredChannel channel) {
        return channel.getConnectionId() == null
                ? isActive(source) && channel.getSlackTeamId().equals(source.providerAccountId())
                : channel.getConnectionId() == source.connectionId();
    }

    private Optional<SlackMonitoredChannel> find(Source source, String nativeId) {
        return channels.findByWorkspaceIdAndSlackChannelId(source.workspaceId(), nativeId)
                .filter(channel -> belongsTo(source, channel));
    }

    private Optional<SlackMonitoredChannel> findIncluded(Source source, String nativeId) {
        return find(source, nativeId).filter(channel -> channel.getConsentState() != ConsentState.REVOKED);
    }

    private SlackMonitoredChannel requireIncluded(Source source, String nativeId) {
        return findIncluded(source, nativeId).orElseThrow(() -> notFound(nativeId));
    }

    private static EntityNotFoundException notFound(String nativeId) {
        return new EntityNotFoundException("Slack channel", nativeId);
    }
}
