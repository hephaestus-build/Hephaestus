package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Actor;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes.Discussion;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabObservations.Change;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.BaseGitLabProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.dto.GitLabNoteEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestProcessor.StoredVersion;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.dto.GitLabMergeRequestEventDTO;
import de.tum.cit.aet.hephaestus.context.sync.inbox.IntegrationEvents;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.WebClientResponseException;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
public class GitLabDeliveries {
    private static final Pattern MENTION = Pattern.compile("(?i)(?<![\\w-])@hephaestus(?![\\w-])");
    private final GitLabSelection selection;
    private final GitLabDiscussionReads discussions;
    private final Integration<?, ?, Change, ?> integration;
    private final EventRouter.Routing routing;
    private final ConnectionClients clients;
    private final TransactionTemplate transactions;

    public void merge(Event event, GitLabMergeRequestEventDTO payload, StoredVersion stored, EventSteps steps) {
        if (event.workspaceId() == null
                || event.connectionId() == null
                || payload.project() == null
                || payload.objectAttributes() == null
                || payload.isConfidential()) return;
        var receiver = new Receiver(event.workspaceId(), event.connectionId());
        var subject = selection
                .merge(
                        receiver,
                        payload.project().id(),
                        stored.nativeId(),
                        payload.objectAttributes().authorId())
                .orElse(null);
        if (subject == null) return;
        var change = new GitLabObservations.Merge(subject.id(), subject.actor(), stored, payload);
        IntegrationEvents.deliver(integration, change, event, steps, transactions, routing, clients::open);
    }

    public void note(Event event, GitLabNoteEventDTO payload, EventSteps steps) {
        var note = payload.objectAttributes();
        if (event.workspaceId() == null
                || event.connectionId() == null
                || payload.project() == null
                || payload.project().id() == null
                || !payload.namesParentIn(payload.project().id())
                || payload.isConfidentialIssue()
                || payload.isInternalNote()
                || payload.isSystemNote()
                || note == null
                || note.note() == null
                || note.authorId() == null
                || note.noteableId() == null) return;
        var what = switch (payload.actionType()) {
            case CREATE -> EventType.COMMENT_ADDED;
            case UPDATE -> EventType.COMMENT_EDITED;
            default -> null;
        };
        if (what == null) return;
        var receiver = new Receiver(event.workspaceId(), event.connectionId());
        var type = payload.mergeRequest() != null ? ItemKind.GITLAB_MERGE_REQUEST : ItemKind.GITLAB_WORK_ITEM;
        var work = selection
                .parent(receiver, payload.project().id(), note.noteableId(), type, note.id(), note.authorId())
                .orElse(null);
        if (work == null) return;
        var client = clients.open(receiver);
        var account = client.principal().account();
        List<Discussion> threads;
        try {
            threads = client.send(GitLabNotes.DISCUSSIONS, work.subject());
        } catch (WebClientResponseException refusal) {
            if (!(ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now())
                    instanceof ProviderReply.NotFound)) throw refusal;
            // GitLab deleted the item after this comment.
            return;
        }
        for (var discussion : threads) {
            if (!discussion.visible(work.nativeId())
                    || (note.discussionId() != null && !note.discussionId().equals(discussion.id()))) continue;
            var live = discussion.notes().stream()
                    .filter(n -> n.id() == note.id()
                            && n.author().id() == note.authorId()
                            && note.note().equals(n.body()))
                    .findFirst()
                    .orElse(null);
            if (live == null || live.by(account)) continue;
            var pin = discussions.pin(work, client.principal().server(), discussion, live);
            if (pin.isEmpty()) return;
            var root = discussion.notes().getFirst();
            var parent = root.id() == live.id()
                    ? Optional.<String>empty()
                    : Optional.of(root.location(discussion.id()).object());
            var address = parent.isPresent() && root.by(account)
                    ? Address.REPLY_TO_US
                    : MENTION.matcher(note.note()).find() ? Address.MENTION : Address.SHARED;
            var state = integration
                    .current(client, work.id(), Optional.of(discussion.id()))
                    .orElse(null);
            if (state == null) return;
            var message = new GitLabObservations.Message(
                    Long.parseLong(work.id()),
                    what,
                    state.threadState(),
                    state.version(),
                    discussion.id(),
                    live.location(discussion.id()).object(),
                    parent,
                    Boolean.TRUE.equals(live.author().bot()) ? Actor.BOT : Actor.PERSON,
                    live.author().id(),
                    Optional.ofNullable(BaseGitLabProcessor.parseGitLabTimestamp(note.updatedAt())),
                    address,
                    pin.orElseThrow());
            IntegrationEvents.deliver(integration, message, event, steps, transactions, routing, clients::open);
            return;
        }
    }
}
