package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.thread;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.queries.ItemImports;
import de.tum.cit.aet.hephaestus.context.queries.ItemIndexService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The caller holds the channel and has erased the copies that depend on its messages. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class SlackThreadRemoval {
    private final SlackThreadRepository threads;
    private final ItemImports imports;
    private final ItemIndexService items;
    private final GitProviderRegistry providers;

    public Optional<Long> itemOf(long workspaceId, long threadId) {
        return threads.itemId(workspaceId, threadId);
    }

    /** A later erasure can still reach a retained answer after the thread was removed. */
    public List<Long> agedItemsOf(long workspaceId, String teamId, String channelId, String threadTs) {
        return providers
                .findServerId(IntegrationKind.SLACK.name(), SlackConversationIdentityResolver.SLACK_SERVER_URL)
                .flatMap(server ->
                        items.findNative(workspaceId, server, ThreadEvents.THREAD, place(teamId, channelId, threadTs)))
                .stream()
                .toList();
    }

    public List<Long> itemIds(long workspaceId, List<Long> threadIds) {
        return threads.findPlaces(workspaceId, threadIds.toArray(Long[]::new)).stream()
                .map(SlackThreadRepository.Place::getItemId)
                .toList();
    }

    public void remove(long workspaceId, List<Long> threadIds) {
        if (threadIds.isEmpty()) return;
        for (var thread : threads.findPlaces(workspaceId, threadIds.toArray(Long[]::new))) {
            var source = new WorkspaceConnectionRef(
                    IntegrationKind.SLACK, workspaceId, thread.getSlackTeamId(), thread.getConnectionId());
            imports.withdraw(source, thread.getItemId());
        }
    }

    public static String place(String teamId, String channelId, String threadTs) {
        return teamId + "/" + channelId + "/" + threadTs;
    }
}
