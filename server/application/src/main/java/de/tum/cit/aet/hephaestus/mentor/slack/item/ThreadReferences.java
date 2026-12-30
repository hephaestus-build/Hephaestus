package de.tum.cit.aet.hephaestus.mentor.slack.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemReferenceSource;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
public class ThreadReferences implements ItemReferenceSource {
    private final SlackThreadRepository threads;
    private final MessageTeams connections;
    private final ItemOrigins.References words;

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
        if (team == null || team.workspaceId() != workspaceId || team.teamId().isBlank()) return Map.of();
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
            result.put(
                    id,
                    new ProviderReference.Visible(
                            "AVAILABLE",
                            Long.toString(row),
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
                            ProviderReference.UNAVAILABLE));
        }
        return result;
    }
}
