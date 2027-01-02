package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests.Conversation;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests.Message;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubObservations.Change;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.dto.GitHubIssueCommentEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.dto.GitHubPullRequestEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.dto.GitHubPullRequestReviewCommentEventDTO;
import de.tum.cit.aet.hephaestus.context.sync.inbox.IntegrationEvents;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** The native writer commits before any live read. The decision has its own inbox claim. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitHubDeliveries {
    private static final Pattern MENTION = Pattern.compile("(?i)(?<![\\w-])@hephaestus(?![\\w-])");
    private final GitHubSubjects subjects;
    private final GitHubDiscussion discussion;
    private final Integration<?, ?, Change, ?> integration;
    private final EventRouter.Routing routing;
    private final ConnectionClients clients;
    private final TransactionTemplate transactions;

    public void pull(Event event, GitHubPullRequestEventDTO payload, EventSteps steps) {
        var pull = payload.pullRequest();
        if (pull == null || pull.head() == null || payload.repository() == null) return;
        var type = switch (payload.actionType()) {
            case OPENED -> EventType.OPENED;
            case READY_FOR_REVIEW -> EventType.READY_FOR_REVIEW;
            case SYNCHRONIZE -> EventType.NEW_VERSION;
            case CLOSED -> pull.isMerged() ? EventType.MERGED : EventType.CLOSED;
            case REOPENED -> EventType.REOPENED;
            case CONVERTED_TO_DRAFT -> EventType.RETURNED_TO_DRAFT;
            default -> null;
        };
        if (type == null) return;
        var subject =
                find(event, payload.repository().fullName(), pull.number()).orElse(null);
        if (subject == null
                || !ItemKind.GITHUB_PULL_REQUEST.equals(subject.kind().value())) return;
        var state = pull.isMerged()
                ? "merged"
                : Boolean.TRUE.equals(pull.isDraft()) ? "draft" : Objects.requireNonNullElse(pull.state(), "open");
        var fact = new Change(
                subject.itemId(),
                type,
                state,
                new ProviderVersion(pull.head().sha()),
                pull.author(),
                switch (payload.actionType()) {
                    case OPENED -> pull.createdAt();
                    case CLOSED -> pull.isMerged() ? pull.mergedAt() : pull.closedAt();
                    default -> null;
                },
                null,
                null,
                null,
                Address.SHARED,
                Optional.empty());
        IntegrationEvents.deliver(integration, fact, event, steps, transactions, routing, clients::open);
    }

    public void issue(Event event, GitHubIssueCommentEventDTO payload, EventSteps steps) {
        var comment = payload.comment();
        if (comment == null || comment.id() == null || payload.issue() == null || payload.repository() == null) return;
        comment(
                event,
                steps,
                payload.repository().fullName(),
                payload.issue().number(),
                payload.action(),
                false,
                comment.id(),
                null,
                comment.author(),
                comment.body(),
                comment.updatedAt());
    }

    public void review(Event event, GitHubPullRequestReviewCommentEventDTO payload, EventSteps steps) {
        var comment = payload.comment();
        if (comment == null || payload.pullRequest() == null || payload.repository() == null) return;
        comment(
                event,
                steps,
                payload.repository().fullName(),
                payload.pullRequest().number(),
                payload.action(),
                true,
                comment.id(),
                comment.inReplyToId(),
                comment.author(),
                comment.body(),
                comment.updatedAt());
    }

    private Optional<GitHubSubjects.Subject> find(Event event, String repository, int number) {
        if (event.workspaceId() == null || event.connectionId() == null) return Optional.empty();
        return subjects.byNumber(event.workspaceId(), event.connectionId(), repository, number);
    }

    private void comment(
            Event event,
            EventSteps steps,
            String repository,
            int number,
            String action,
            boolean review,
            long id,
            @Nullable Long parent,
            @Nullable GitHubUserDTO author,
            String body,
            @Nullable Instant at) {
        // The native deletion handler already withdraws receipts and erases the comment.
        // A verified deletion must also finish when the workspace cannot open a client.
        var type = switch (action) {
            case "created" -> EventType.COMMENT_ADDED;
            case "edited" -> EventType.COMMENT_EDITED;
            default -> null;
        };
        if (type == null) return;
        var subject = find(event, repository, number).orElse(null);
        if (subject == null
                || (review
                        && !ItemKind.GITHUB_PULL_REQUEST.equals(subject.kind().value()))) return;
        var receiver =
                new Receiver(Objects.requireNonNull(event.workspaceId()), Objects.requireNonNull(event.connectionId()));
        var client = clients.open(receiver);
        var conversation = new Conversation(subject.nameWithOwner(), number, review, Optional.empty());
        var message = conversation.prefix() + id;
        var thread = review ? Long.toString(parent == null ? id : parent) : message;
        String replyTo = parent == null ? null : conversation.prefix() + parent;
        Address address = Address.SHARED;
        if (author == null || author.id() == null) return;
        List<Message> messages;
        try {
            messages = client.send(GitHubRequests.MESSAGES, conversation);
        } catch (WebClientResponseException refusal) {
            if (!(ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now())
                    instanceof ProviderReply.NotFound)) throw refusal;
            // GitHub deleted the item after this comment.
            return;
        }
        var verified = messages.stream()
                .filter(m -> m.id() == id
                        && m.by(Long.toString(author.id()))
                        && Objects.equals(m.parent(), parent)
                        && Objects.equals(m.body(), body))
                .findFirst();
        if (verified.isEmpty()) return;
        var pin = discussion.pin(client, subject, conversation, verified.orElseThrow());
        if (pin.isEmpty()) return;
        if (parent != null
                && messages.stream()
                        .anyMatch(
                                m -> m.id() == parent && m.by(client.principal().account())))
            address = Address.REPLY_TO_US;
        else if (MENTION.matcher(body).find()) address = Address.MENTION;
        var state = integration
                .current(client, Long.toString(subject.itemId()), Optional.of(thread))
                .orElse(null);
        if (state == null) return;
        var change = new Change(
                subject.itemId(),
                type,
                state.threadState(),
                state.version(),
                author,
                at,
                thread,
                message,
                replyTo,
                address,
                pin);
        IntegrationEvents.deliver(integration, change, event, steps, transactions, routing, clients::open);
    }
}
