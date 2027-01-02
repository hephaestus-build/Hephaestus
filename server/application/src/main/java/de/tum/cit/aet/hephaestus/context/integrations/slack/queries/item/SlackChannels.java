package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import de.tum.cit.aet.hephaestus.context.integrations.slack.access.item.ChannelReaders;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRows;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

/** The monitored channels in which one reader can read a thread. */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
public class SlackChannels {
    private final ChannelReaders readers;
    private final SlackMonitoredChannelRepository channels;
    private final SlackThreadRows rows;
    private final TransactionOperations transactions;

    record OpenChannel(SlackMonitoredChannel channel, boolean restricted) {}

    /** A channel that is paused, archived or closed to the reader is left out, and nothing says that there is one. */
    List<OpenChannel> of(long workspaceId, long accountId, ChannelReaders.Open open) {
        if (open.channels().isEmpty()) return List.of();
        return Objects.requireNonNull(transactions.execute(status -> {
            var written = new HashMap<Long, Set<String>>();
            return channels.findByWorkspaceIdAndConsentState(workspaceId, ConsentState.ACTIVE).stream()
                    // Until the channel was told, a reader sees only the threads that they wrote in.
                    .filter(channel -> channel.getReadersNoticeAt() != null
                            || (channel.getConnectionId() != null
                                    && written.computeIfAbsent(
                                                    channel.getConnectionId(),
                                                    id -> Set.copyOf(rows.written(workspaceId, id, accountId)))
                                            .contains(channel.getSlackChannelId())))
                    .flatMap(channel -> open.channels().stream()
                            .filter(found -> Objects.equals(found.connectionId(), channel.getConnectionId())
                                    && found.teamId().equals(channel.getSlackTeamId())
                                    && found.channelId().equals(channel.getSlackChannelId()))
                            .map(found -> new OpenChannel(channel, found.restricted())))
                    .toList();
        }));
    }

    @Transactional(propagation = Propagation.NEVER)
    public List<SlackChannelDTO> list(long workspaceId, long accountId) {
        return of(workspaceId, accountId, readers.open(workspaceId, accountId)).stream()
                .map(readable -> SlackChannelDTO.from(readable.channel(), readable.restricted()))
                .sorted(Comparator.comparing(SlackChannelDTO::name, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(SlackChannelDTO::id))
                .toList();
    }
}
