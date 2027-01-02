package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemReferenceSource;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.item.ChannelReaders;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackHistory;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
public class ThreadReferences implements ItemReferenceSource.Live {
    private final SlackThreadRepository threads;
    private final MessageTeams connections;
    private final ItemOrigins.References words;
    private final ChannelReaders readers;
    private final SlackMessageRepository messages;
    private final TransactionOperations transactions;
    private final Clock clock;

    @Override
    public Batch authorize(long workspaceId, long accountId, Collection<ItemRef> items) {
        if (accountId <= 0) return Map::of;
        var candidates = whole(workspaceId, items);
        var ids = candidates.values().stream()
                .filter(ProviderReference.Visible.class::isInstance)
                .map(ProviderReference.Visible.class::cast)
                .map(reference -> Long.valueOf(reference.id()))
                .toList();
        var live = readers.checkBatch(workspaceId, accountId, ids).orElse(null);
        if (live == null) return Map::of;
        return () -> recheck(workspaceId, items, candidates, live);
    }

    /** For threads that the reader's proof already covers. */
    Map<Long, Preview> admitted(long workspaceId, Collection<ItemRef> items, ChannelReaders.Batch live) {
        return recheck(workspaceId, items, whole(workspaceId, items), live);
    }

    private Map<Long, Preview> recheck(
            long workspaceId,
            Collection<ItemRef> items,
            Map<Long, ProviderReference> candidates,
            ChannelReaders.Batch live) {
        var result = transactions.execute(status -> {
            var previews = new HashMap<Long, Preview>();
            var checked = live.recheck();
            var activity = new HashMap<Long, SlackMessageRepository.Activity>();
            var groups = new HashMap<MessageTeam, Set<Long>>();
            checked.forEach((id, grant) -> groups.computeIfAbsent(grant.team(), ignored -> new HashSet<>())
                    .add(id));
            groups.forEach((team, threads) -> messages.activity(
                            workspaceId, team.connection().connectionId(), team.teamId(), threads)
                    .forEach(row -> activity.put(row.getThreadId(), row)));
            var current = whole(workspaceId, items);
            var finalCheck = live.recheck();
            var threadIds = threads.threadIds(workspaceId, items);
            for (var item : items) {
                var id = threadIds.get(item);
                var connection = item.connectionId();
                if (id == null
                        || connection == null
                        || item.workspaceId() != workspaceId
                        || !(current.get(item.itemId()) instanceof ProviderReference.Visible reference)
                        || !reference.equals(candidates.get(item.itemId()))
                        || !id.toString().equals(reference.id())
                        || !connection.toString().equals(reference.origin().sourceKey())
                        || !ThreadEvents.THREAD.equals(item.kind())
                        || !IntegrationKind.SLACK.name().equals(item.sourceTool())) continue;
                var verified = finalCheck.get(id);
                var latest = activity.get(id);
                if (verified == null
                        || latest == null
                        || !connection.equals(verified.thread().getConnectionId())
                        || verified.team().connection().connectionId() != connection
                        || !verified.team().teamId().equals(verified.thread().getSlackTeamId())) continue;
                var preview = activity(reference, verified.thread(), latest, verified.team());
                if (preview != null) previews.put(item.itemId(), preview);
            }
            return previews;
        });
        return result == null ? Map.of() : result;
    }

    private @Nullable Preview activity(
            ProviderReference.Visible reference,
            SlackThreadRepository.SettledCandidateRow thread,
            SlackMessageRepository.Activity latest,
            MessageTeam team) {
        var channel = thread.getSlackChannelId();
        var root = thread.getSlackThreadTs();
        String ts = latest.getLatestTs();
        var sent = SlackTs.toInstant(ts);
        if (sent == null || !SlackTs.ofInstant(sent).equals(ts) || ts.compareTo(root) < 0) return null;
        var edit = latest.getLatestEdit();
        boolean edited = edit != null && edit.isAfter(sent);
        var at = edited ? edit : sent;
        if (at == null || at.isAfter(clock.instant())) return null;
        var place = reference
                .origin()
                .channel(channel, thread.getSlackChannelName(), SlackLinks.channel(team, channel))
                .asPlace();
        return new Preview(
                reference(
                        reference.id(),
                        reference.origin(),
                        reference.noun(),
                        place,
                        // A list has no fresh Slack response for the opening. The thread view checks it on open.
                        SlackTs.isAfter(root, clock.instant().minus(SlackHistory.VISIBLE_HISTORY))
                                ? title(latest.getOpening())
                                : null,
                        SlackLinks.message(team, channel, root, root)),
                at,
                null,
                edited ? "EDIT" : ts.equals(root) ? "MESSAGE" : "REPLY");
    }

    /** Only the person's own turn admits here, because nobody asked Slack. {@link #authorize} asks it. */
    @Override
    public Map<Long, ProviderReference> references(long workspaceId, long accountId, Collection<ItemRef> items) {
        return read(
                workspaceId,
                items,
                (connection, team, ids) -> threads.references(workspaceId, connection, accountId, team, ids));
    }

    /** For a caller that also holds the reader's proof. */
    Map<Long, ProviderReference> whole(long workspaceId, Collection<ItemRef> items) {
        return read(workspaceId, items, (connection, team, ids) -> threads.whole(workspaceId, connection, team, ids));
    }

    private interface Rows {
        List<Long> select(long connection, String team, Set<Long> ids);
    }

    private Map<Long, ProviderReference> read(long workspaceId, Collection<ItemRef> items, Rows rows) {
        var grouped = new HashMap<Long, Map<Long, Long>>();
        var threadIds = threads.threadIds(workspaceId, items);
        for (var item : items) {
            Long source = threadIds.get(item);
            Long connection = item.connectionId();
            if (source != null
                    && connection != null
                    && item.workspaceId() == workspaceId
                    && ThreadEvents.THREAD.equals(item.kind())
                    && IntegrationKind.SLACK.name().equals(item.sourceTool()))
                grouped.computeIfAbsent(connection, ignored -> new HashMap<>()).put(source, item.itemId());
        }
        var result = new HashMap<Long, ProviderReference>();
        grouped.forEach((connection, ids) -> result.putAll(read(workspaceId, connection, ids, rows)));
        return result;
    }

    private Map<Long, ProviderReference> read(long workspaceId, long connectionId, Map<Long, Long> ids, Rows rows) {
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
        for (var row : rows.select(connectionId, team.teamId(), ids.keySet())) {
            var id = ids.get(row);
            if (id == null) continue;
            // Only the live preview names the channel, the title and the address.
            result.put(id, reference(Long.toString(row), origin, noun, ProviderReference.UNAVAILABLE, null, null));
        }
        return result;
    }

    private static @Nullable String title(@Nullable String opening) {
        if (opening == null || opening.isBlank()) return null;
        int length = opening.codePointCount(0, opening.length());
        String lead = length > 160 ? opening.substring(0, opening.offsetByCodePoints(0, 160)) : opening;
        lead = lead.strip().replaceAll("\\s+", " ");
        if (lead.isBlank()) return null;
        return length > 160 ? lead + "…" : lead;
    }

    private static ProviderReference.Visible reference(
            String id,
            ProviderReference.Origin origin,
            ProviderReference.Noun noun,
            ProviderReference.Place place,
            @Nullable String title,
            @Nullable String url) {
        return new ProviderReference.Visible(
                "AVAILABLE",
                id,
                ThreadEvents.THREAD.value(),
                origin,
                noun,
                null,
                title,
                null,
                url,
                null,
                null,
                null,
                place);
    }
}
