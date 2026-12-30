package de.tum.cit.aet.hephaestus.mentor.slack.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemReferenceSource;
import java.time.Clock;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
public class ThreadReferences implements ItemReferenceSource {
    private final SlackThreadRepository threads;
    private final MessageTeams connections;
    private final ItemOrigins.References words;
    private final ChannelReaders readers;
    private final SlackMessageRepository messages;
    private final TransactionOperations transactions;
    private final Clock clock;

    @Override
    public Map<Long, Preview> preview(long workspaceId, long accountId, Collection<ItemRef> items) {
        if (accountId <= 0) return Map.of();
        var result = new HashMap<Long, Preview>();
        var candidates = references(workspaceId, accountId, items);
        var checked = readers.checkBatch(
                workspaceId,
                accountId,
                candidates.values().stream()
                        .filter(ProviderReference.Visible.class::isInstance)
                        .map(ProviderReference.Visible.class::cast)
                        .map(reference -> Long.valueOf(reference.id()))
                        .toList());
        for (var item : items) {
            var id = item.sourceId();
            var connection = item.connectionId();
            if (id == null
                    || connection == null
                    || item.workspaceId() != workspaceId
                    || !(candidates.get(item.itemId()) instanceof ProviderReference.Visible reference)
                    || !id.toString().equals(reference.id())
                    || !connection.toString().equals(reference.origin().sourceKey())
                    || !ThreadEvents.THREAD.equals(item.kind())
                    || !IntegrationKind.SLACK.name().equals(item.sourceTool())) continue;
            var live = checked.get(id);
            if (live == null) continue;
            var preview =
                    transactions.execute(status -> activity(workspaceId, accountId, id, connection, reference, live));
            if (preview != null) result.put(item.itemId(), preview);
        }
        return result;
    }

    private @Nullable Preview activity(
            long workspaceId,
            long reader,
            long id,
            long connection,
            ProviderReference.Visible reference,
            ChannelReaders.Proof live) {
        var team = connections.findUse(workspaceId, connection).allowed().orElse(null);
        var thread = threads.findConsentedCandidateRow(workspaceId, id).orElse(null);
        if (team == null
                || thread == null
                || !Long.valueOf(connection).equals(thread.getConnectionId())
                || !team.teamId().equals(thread.getSlackTeamId())
                || thread.getConsentId() == null
                || thread.getIngestAfter() == null
                || !live.permits(reader, team, thread.getSlackChannelId())) return null;
        var channel = thread.getSlackChannelId();
        var root = thread.getSlackThreadTs();
        var latest = messages.activity(workspaceId, connection, team.teamId(), channel, root)
                .orElse(null);
        if (latest == null) return null;
        String ts = latest.getLatestTs();
        var sent = SlackTs.toInstant(ts);
        if (sent == null || !SlackTs.ofInstant(sent).equals(ts) || ts.compareTo(root) < 0) return null;
        var edit = latest.getLatestEdit();
        boolean edited = edit != null && edit.isAfter(sent);
        var at = edited ? edit : sent;
        if (at == null
                || at.isAfter(clock.instant())
                || !threads.references(workspaceId, connection, reader, team.teamId(), List.of(id))
                        .contains(id)
                || !live.permits(reader, team, channel)) return null;
        var place = reference
                .origin()
                .channel(channel, thread.getSlackChannelName())
                .asPlace();
        return new Preview(
                reference(reference.id(), reference.origin(), reference.noun(), place),
                at,
                null,
                edited ? "EDIT" : ts.equals(root) ? "MESSAGE" : "REPLY");
    }

    @Override
    public Map<Long, ProviderReference> references(long workspaceId, long accountId, Collection<ItemRef> items) {
        var grouped = new HashMap<Long, Map<Long, Long>>();
        for (var item : items) {
            Long source = item.sourceId();
            Long connection = item.connectionId();
            if (source != null
                    && connection != null
                    && item.workspaceId() == workspaceId
                    && ThreadEvents.THREAD.equals(item.kind())
                    && IntegrationKind.SLACK.name().equals(item.sourceTool()))
                grouped.computeIfAbsent(connection, ignored -> new HashMap<>()).put(source, item.itemId());
        }
        var result = new HashMap<Long, ProviderReference>();
        grouped.forEach((connection, ids) -> result.putAll(references(workspaceId, connection, accountId, ids)));
        return result;
    }

    private Map<Long, ProviderReference> references(
            long workspaceId, long connectionId, long accountId, Map<Long, Long> ids) {
        var team = connections.findUse(workspaceId, connectionId).allowed().orElse(null);
        if (team == null
                || team.workspaceId() != workspaceId
                || team.connection().connectionId() != connectionId
                || team.teamId().isBlank()) return Map.of();
        var provider = team.connection().kind();
        var origin =
                ProviderReference.Origin.connection(team.connection().connectionId(), provider, "https://slack.com");
        var name = words.name(provider.name(), ThreadEvents.THREAD.value());
        var noun = new ProviderReference.Noun(name.one(), name.many());
        var result = new HashMap<Long, ProviderReference>();
        for (var row : threads.references(workspaceId, connectionId, accountId, team.teamId(), ids.keySet())) {
            var id = ids.get(row);
            if (id == null) continue;
            // A turn proves participation in this thread. It cannot prove current access to the whole channel.
            result.put(id, reference(Long.toString(row), origin, noun, ProviderReference.UNAVAILABLE));
        }
        return result;
    }

    private static ProviderReference.Visible reference(
            String id, ProviderReference.Origin origin, ProviderReference.Noun noun, ProviderReference.Place place) {
        return new ProviderReference.Visible(
                "AVAILABLE",
                id,
                ThreadEvents.THREAD.value(),
                origin,
                noun,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                place);
    }
}
