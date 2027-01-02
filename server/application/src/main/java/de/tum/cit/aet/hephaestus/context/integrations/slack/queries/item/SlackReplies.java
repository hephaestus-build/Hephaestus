package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import com.slack.api.model.Message;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Absence;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Performed;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.ReversibleAction;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Target;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput.Reach;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Act;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Usage;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ActionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ReadClient;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackRequests;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackRequests.Write;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackConversationPosts;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackAccess;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.LinkHosts;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
public class SlackReplies {
    private final SlackAccess access;
    private final SlackThreadRepository threads;
    private final LinkHosts hosts;

    public List<Act<?>> declarations() {
        var reply = new ReversibleAction<>("slack.reply", Post.class, Absence.INCONCLUSIVE, new Replies());
        return List.of(
                Act.directMessage(
                        new ActionHandler.Irreversible<>(
                                "slack.direct",
                                ActionInput.DirectMessage.class,
                                Absence.INCONCLUSIVE,
                                new StartMessage()),
                        Set.of(SlackRequests.START)),
                new Act<>(
                        Operation.REPLY,
                        reply,
                        Set.of(SlackRequests.POST),
                        Set.of(SlackRequests.DELETE),
                        new Usage<>(
                                "Answer the addressed question in its thread. Link to the work that supports your answer.",
                                (input, state) -> new Post(
                                        input.address().item(),
                                        input.address().thread(),
                                        input instanceof ActionInput.Reply r ? r.text() : "",
                                        input instanceof ActionInput.Reply r ? r.reach() : Reach.THREAD),
                                Set.of(Reach.TOP, Reach.BOTH))),
                new Act<>(
                        Operation.EDIT,
                        new ActionHandler.Edit<>(
                                "slack.edit", Correction.class, Absence.INCONCLUSIVE, new Corrections(), Set.of(reply)),
                        Set.of(SlackRequests.EDIT),
                        Set.of(),
                        new Usage<>(
                                "Correct your own reply in place.",
                                (input, state) -> new Correction((ActionInput.Edit) input))),
                new Act<>(
                        Operation.REACT,
                        new ReversibleAction<>("slack.react", Reaction.class, Absence.INCONCLUSIVE, new Reactions()),
                        Set.of(SlackRequests.REACT),
                        Set.of(SlackRequests.UNREACT),
                        new Usage<>(
                                "React to a message in this thread. Use the Slack emoji name without colons.",
                                (input, state) -> Reaction.from(input))));
    }

    public record Post(String item, Optional<String> thread, String text, Reach reach) implements Target {
        @Override
        public String toString() {
            return "Slack reply";
        }
    }

    public record Correction(String item, Optional<String> thread, String originalKey, Location location, String text)
            implements ActionHandler.EditTarget {
        Correction(ActionInput.Edit e) {
            this(e.address().item(), e.address().thread(), e.originalKey(), e.message(), e.text());
        }

        @Override
        public String toString() {
            return "Slack correction";
        }
    }

    public record Reaction(String item, Optional<String> thread, Optional<Location> message) implements Target {
        static Reaction from(ActionInput input) {
            var address = input.address();
            if (input instanceof ActionInput.Remove)
                return new Reaction(address.item(), address.thread(), Optional.empty());
            var react = (ActionInput.React) input;
            if (!react.emoji().matches("[a-z0-9_+-]{1,64}")) throw new IllegalArgumentException("Invalid Slack emoji");
            return new Reaction(
                    address.item(),
                    address.thread(),
                    Optional.of(new Location(react.message().object(), react.emoji())));
        }
    }

    private SlackRequests.ChannelThread address(ReadClient client, Target target) {
        var row = access.inChannel(
                        client.principal(),
                        Long.parseLong(target.item()),
                        target.thread().orElseThrow())
                .orElseThrow(SecurityException::new);
        return new SlackRequests.ChannelThread(row.channel(), row.root());
    }

    /** An answer outside the thread of its question is the first message of its own thread. */
    private static Optional<SlackRequests.ChannelThread> at(SlackRequests.ChannelThread address, Location location) {
        return address.root().equals(location.place())
                ? Optional.of(address)
                : Optional.of(new SlackRequests.ChannelThread(address.channel(), location.place()))
                        .filter(top -> location.object().equals(top.root()));
    }

    private static List<Message> messages(ReadClient client, SlackRequests.ChannelThread address) {
        return client.send(SlackRequests.REPLIES, address).stream()
                .filter(m -> m.getTs() != null
                        && (m.getChannel() == null || address.channel().equals(m.getChannel()))
                        && (address.root().equals(m.getThreadTs())
                                || address.root().equals(m.getTs())))
                .toList();
    }

    private static Optional<Message> own(ReadClient client, SlackRequests.ChannelThread address, Location location) {
        return at(address, location).stream()
                .flatMap(thread -> messages(client, thread).stream())
                .filter(m -> location.object().equals(m.getTs())
                        && client.principal().account().equals(m.getUser()))
                .findFirst();
    }

    private static Performed receipt(String ts, String root) {
        return new Performed(List.of(new Location(ts, root)));
    }

    private final class StartMessage implements ActionHandler<ActionInput.DirectMessage> {
        @Override
        public PerformResult perform(Action<ActionInput.DirectMessage, ActionClient> action) {
            var destination = new SlackRequests.Member(action.target().subject());
            var result = action.client()
                    .sendAtTransport(
                            SlackRequests.START,
                            permit -> SlackConversationPosts.reply(
                                    destination,
                                    "",
                                    action.target().text(),
                                    action.marker(),
                                    hosts.of(action.client().principal().workspace()),
                                    permit));
            return result.accepted() ? receipt(result.stamp(), result.channel()) : Failure.REFUSED;
        }

        @Override
        public FindResult find(Action<ActionInput.DirectMessage, ConnectionClient> action) {
            return Failure.UNKNOWN;
        }
    }

    private final class Replies implements ActionHandler.Reversible<Post> {
        @Override
        public PerformResult perform(Action<Post, ActionClient> action) {
            var thread = address(action.client(), action.target());
            SlackRequests.Destination destination = switch (action.target().reach()) {
                case THREAD -> thread;
                case TOP -> new SlackRequests.Channel(thread.channel());
                case BOTH -> new SlackRequests.ChannelThread(thread.channel(), thread.root(), true);
            };
            var result = action.client()
                    .sendAtTransport(
                            SlackRequests.POST,
                            guard -> SlackConversationPosts.reply(
                                    destination,
                                    "",
                                    action.target().text(),
                                    action.marker(),
                                    hosts.of(action.client().principal().workspace()),
                                    guard));
            return result.accepted()
                    ? posted(
                            action.client(),
                            action.target(),
                            result.stamp(),
                            action.target().reach() == Reach.TOP ? result.stamp() : thread.root())
                    : Failure.REFUSED;
        }

        @Override
        public FindResult find(Action<Post, ConnectionClient> action) {
            // Only a thread can be read again. Nothing proves that a message in the channel was not sent.
            if (action.target().reach() == Reach.TOP) return Failure.UNKNOWN;
            var destination = address(action.client(), action.target());
            var matches = messages(action.client(), destination).stream()
                    .filter(m -> action.client().principal().account().equals(m.getUser())
                            && m.getMetadata() != null
                            && "hephaestus_reply".equals(m.getMetadata().getEventType())
                            && m.getMetadata().getEventPayload() != null
                            && action.marker()
                                    .equals(m.getMetadata().getEventPayload().get("delivery")))
                    .toList();
            return matches.size() == 1
                    ? posted(
                            action.client(), action.target(), matches.getFirst().getTs(), destination.root())
                    : Failure.UNKNOWN;
        }

        /** Slack tells Hephaestus nothing of its own words, so they are kept when they are known to stand there. */
        private Performed posted(ReadClient client, Post post, String ts, String root) {
            var principal = client.principal();
            try {
                threads.keepOwn(
                        principal.workspace(),
                        principal.connection(),
                        Long.parseLong(post.item()),
                        ts,
                        root,
                        post.reach() != Reach.THREAD,
                        post.text());
            } catch (RuntimeException failure) {
                // The message stands in Slack. A failure here must not send it again.
                log.warn(
                        "Could not keep an own Slack message: error={}",
                        failure.getClass().getSimpleName());
            }
            return receipt(ts, root);
        }

        @Override
        public UndoResult undo(PerformedAction<Post, ActionClient> action) {
            var destination = address(action.client(), action.original().target());
            var location = action.locations().getFirst();
            if (at(destination, location).isEmpty()) return UndoResult.REFUSED;
            var result = action.client()
                    .sendAtTransport(
                            SlackRequests.DELETE, guard -> new Write(destination, location.object(), "", "", guard));
            if (!result.accepted()) return UndoResult.REFUSED;
            var principal = action.client().principal();
            threads.forgetOwn(principal.workspace(), principal.team(), destination.channel(), location.object());
            return UndoResult.UNDONE;
        }

        @Override
        public Optional<String> preview(ConnectionClient client, ActionInput.Address target, Location location) {
            return own(client, address(client, target), location).map(Message::getText);
        }
    }

    private final class Corrections implements ActionHandler<Correction> {
        @Override
        public PerformResult perform(Action<Correction, ActionClient> action) {
            var target = action.target();
            var destination = address(action.client(), target);
            if (at(destination, target.location()).isEmpty()) return Failure.REFUSED;
            var result = action.client()
                    .sendAtTransport(
                            SlackRequests.EDIT,
                            guard -> SlackConversationPosts.reply(
                                    destination,
                                    target.location().object(),
                                    target.text(),
                                    "",
                                    hosts.of(action.client().principal().workspace()),
                                    guard));
            return result.accepted()
                    ? corrected(
                            action.client(),
                            destination,
                            target,
                            receipt(result.stamp(), target.location().place()))
                    : Failure.REFUSED;
        }

        private Performed corrected(
                ReadClient client, SlackRequests.ChannelThread thread, Correction target, Performed done) {
            var principal = client.principal();
            threads.correctOwn(
                    principal.workspace(),
                    principal.team(),
                    thread.channel(),
                    target.location().object(),
                    target.text());
            return done;
        }

        @Override
        public FindResult find(Action<Correction, ConnectionClient> action) {
            var target = action.target();
            var thread = address(action.client(), target);
            return own(action.client(), thread, target.location())
                            .filter(m -> m.getBlocks() != null
                                    && !m.getBlocks().isEmpty()
                                    && SlackConversationPosts.answer(
                                                    target.text(),
                                                    hosts.of(action.client()
                                                            .principal()
                                                            .workspace()))
                                            .getFirst()
                                            .equals(m.getBlocks().getFirst()))
                            .isPresent()
                    ? corrected(action.client(), thread, target, new Performed(List.of(target.location())))
                    : Failure.UNKNOWN;
        }
    }

    private final class Reactions implements ActionHandler.Reversible<Reaction> {
        @Override
        public PerformResult perform(Action<Reaction, ActionClient> action) {
            var destination = address(action.client(), action.target());
            var location = action.target().message().orElseThrow();
            if (messages(action.client(), destination).stream()
                    .noneMatch(m -> location.object().equals(m.getTs()))) return Failure.REFUSED;
            var result = action.client()
                    .sendAtTransport(
                            SlackRequests.REACT,
                            guard -> new Write(destination, location.object(), location.place(), "", guard));
            return result.accepted() ? new Performed(List.of(location)) : Failure.REFUSED;
        }

        @Override
        public FindResult find(Action<Reaction, ConnectionClient> action) {
            var location = action.target().message().orElseThrow();
            return messages(action.client(), address(action.client(), action.target())).stream()
                            .anyMatch(m -> location.object().equals(m.getTs())
                                    && m.getReactions() != null
                                    && m.getReactions().stream()
                                            .anyMatch(r -> location.place().equals(r.getName())
                                                    && r.getUsers() != null
                                                    && r.getUsers()
                                                            .contains(action.client()
                                                                    .principal()
                                                                    .account())))
                    ? new Performed(List.of(location))
                    : Failure.UNKNOWN;
        }

        @Override
        public UndoResult undo(PerformedAction<Reaction, ActionClient> action) {
            var destination = address(action.client(), action.original().target());
            var location = action.locations().getFirst();
            var result = action.client()
                    .sendAtTransport(
                            SlackRequests.UNREACT,
                            guard -> new Write(destination, location.object(), location.place(), "", guard));
            return result.accepted() ? UndoResult.UNDONE : UndoResult.REFUSED;
        }
    }
}
