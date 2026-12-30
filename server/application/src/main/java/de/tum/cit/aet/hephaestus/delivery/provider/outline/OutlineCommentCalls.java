package de.tum.cit.aet.hephaestus.delivery.provider.outline;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineComments;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineComments.Comment;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionDeclaration.Account;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionPerformer;
import de.tum.cit.aet.hephaestus.delivery.declared.ToolRefusals;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.delivery.spi.OutboundEgressGateway;
import de.tum.cit.aet.hephaestus.work.spi.FollowedDocuments;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * The calls of the actions that a session proposes on a comment of a document. The item of an action is the id of the
 * document. Outline can be off on this server, and then no action is allowed.
 */
@Component
@OutboundEgressGateway
@RequiredArgsConstructor
class OutlineCommentCalls {
    static final String DISCLOSURE = "This comment is AI-generated and can be inaccurate.";

    /** The names that a session uses, as on GitLab. Outline takes the emoji itself. */
    static final Map<String, String> REACTIONS = Map.of(
            "thumbsup", "👍", "thumbsdown", "👎", "tada", "🎉", "heart", "❤️", "rocket", "🚀", "eyes", "👀");

    private final Outline outline;
    private final ObjectProvider<OutlineComments> comments;
    private final ObjectProvider<OutlineContent> content;
    private final FollowedDocuments documents;
    private final OutboundEgressGuard egress;
    private final Clock clock;

    @FunctionalInterface
    interface Write {
        ActionPerformer.Performed write(Work work, ActionPerformer.Call call);
    }

    @FunctionalInterface
    interface Read {
        ActionPerformer.Found read(Work work, ActionPerformer.Call call);
    }

    /** One document, through the connection that the action names. */
    record Work(Access access, UUID document, String user, OutlineComments comments) {
        Optional<Comment> comment(@Nullable UUID id) {
            return id == null
                    ? Optional.empty()
                    : comments.find(access, id)
                            .filter(comment -> document.toString().equals(comment.document()));
        }
    }

    ActionPerformer performer(Write write, Read read) {
        return new ActionPerformer() {
            @Override
            public Allowed allowed(Target target, Account as) {
                if (as != Account.APP) return new Allowed.No("Only the app can take the action.");
                var document = id(target.item());
                if (document == null) return new Allowed.No("The key of the document is not valid.");
                if (access(target).isEmpty() || comments.getIfAvailable() == null)
                    return new Allowed.No("The workspace has no such active connection to Outline.");
                return documents.follows(target.workspaceId(), target.connectionId(), document.toString())
                        ? Allowed.YES
                        : new Allowed.No("The workspace does not follow the document.");
            }

            @Override
            public Performed perform(Call call) {
                try {
                    var work = work(call.target());
                    return work == null
                            ? new Performed.Refused("Outline did not confirm the account of the API key.")
                            : write.write(work, call);
                } catch (RuntimeException failure) {
                    return ToolRefusals.of(IntegrationKind.OUTLINE, failure, clock);
                }
            }

            @Override
            public Found find(Call call) {
                var work = work(call.target());
                return work == null ? new Found.Unknown() : read.read(work, call);
            }
        };
    }

    private Optional<Access> access(ActionPerformer.Target target) {
        return outline.access(target.workspaceId())
                .filter(access -> access.connectionId() == target.connectionId());
    }

    /** @return null when the connection or the user of its key is not confirmed. Then no comment is known as our own */
    private @Nullable Work work(ActionPerformer.Target target) {
        var document = id(target.item());
        var access = access(target).orElse(null);
        var calls = comments.getIfAvailable();
        var reader = content.getIfAvailable();
        if (document == null || access == null || calls == null || reader == null) return null;
        return reader.reader(access, OutlineContent.Mode.DELIVERY)
                .map(user -> new Work(access, document, user, calls))
                .orElse(null);
    }

    private Runnable admit(String operation) {
        return () -> egress.requireDeliveryAllowed(operation);
    }

    // --- Comments ---

    ActionPerformer.Performed reply(Work work, ActionPerformer.Call call) {
        var parent = id(call.input("to"));
        var start = work.comment(parent).orElse(null);
        if (parent == null || start == null)
            return new ActionPerformer.Performed.Refused("The document has no such comment.");
        if (start.parent() != null)
            return new ActionPerformer.Performed.Refused("Only the comment that starts the thread takes a reply.");
        var own = replyId(call.key());
        work.comments()
                .reply(
                        work.access(),
                        own,
                        work.document(),
                        parent,
                        paragraphs(call.input("text")),
                        admit("outline.action-reply"));
        return new ActionPerformer.Performed.Done(own.toString());
    }

    /** A person can delete the reply, so a read that does not find it proves nothing about the write. */
    ActionPerformer.Found findReply(Work work, ActionPerformer.Call call) {
        var own = replyId(call.key());
        return found(work.comment(own).filter(comment -> own(work, comment)).isPresent(), own.toString());
    }

    ActionPerformer.Performed edit(Work work, ActionPerformer.Call call) {
        var reply = id(call.input("reply"));
        var current = work.comment(reply).orElse(null);
        if (reply == null || current == null || !own(work, current))
            return new ActionPerformer.Performed.Refused("The reply is no longer in Outline.");
        work.comments()
                .edit(work.access(), reply, paragraphs(call.input("text")), admit("outline.action-edit"));
        return new ActionPerformer.Performed.Done(reply.toString());
    }

    ActionPerformer.Found findEdit(Work work, ActionPerformer.Call call) {
        String wanted = String.join("\n", paragraphs(call.input("text")));
        String reply = call.input("reply");
        return found(
                work.comment(id(reply))
                        .filter(comment -> own(work, comment) && comment.text().equals(wanted))
                        .isPresent(),
                reply);
    }

    ActionPerformer.Performed remove(Work work, ActionPerformer.Call call) {
        var reply = id(call.input("reply"));
        var current = work.comment(reply).orElse(null);
        // Somebody can have removed it before, and that is what the action wants.
        if (reply == null || current == null) return new ActionPerformer.Performed.Done(call.input("reply"));
        // An admin's key could delete the comment of anybody.
        if (!own(work, current))
            return new ActionPerformer.Performed.Refused("Hephaestus did not write the comment.");
        work.comments().delete(work.access(), reply, admit("outline.action-remove"));
        return new ActionPerformer.Performed.Done(reply.toString());
    }

    ActionPerformer.Found findRemoval(Work work, ActionPerformer.Call call) {
        String reply = call.input("reply");
        return found(work.comment(id(reply)).isEmpty(), reply);
    }

    // --- Reactions ---

    ActionPerformer.Performed react(Work work, ActionPerformer.Call call) {
        var comment = id(call.input("to"));
        String name = call.input("content");
        String emoji = REACTIONS.get(name);
        if (emoji == null) return new ActionPerformer.Performed.Refused("Hephaestus does not use this reaction.");
        if (comment == null || work.comment(comment).isEmpty())
            return new ActionPerformer.Performed.Refused("The document has no such comment.");
        work.comments().react(work.access(), comment, emoji, admit("outline.action-react"));
        return new ActionPerformer.Performed.Done(comment + ":" + name);
    }

    ActionPerformer.Found findReaction(Work work, ActionPerformer.Call call) {
        String reaction = call.input("to") + ":" + call.input("content");
        return found(reacted(work, reaction), reaction);
    }

    ActionPerformer.Performed unreact(Work work, ActionPerformer.Call call) {
        String reaction = call.input("reaction");
        if (!reacted(work, reaction)) return new ActionPerformer.Performed.Done(reaction);
        String[] parts = reaction.split(":", 2);
        work.comments()
                .unreact(
                        work.access(),
                        UUID.fromString(parts[0]),
                        REACTIONS.getOrDefault(parts[1], ""),
                        admit("outline.action-unreact"));
        return new ActionPerformer.Performed.Done(reaction);
    }

    ActionPerformer.Found findNoReaction(Work work, ActionPerformer.Call call) {
        String reaction = call.input("reaction");
        return found(!reacted(work, reaction), reaction);
    }

    /** @param reaction the comment and the name of the reaction, because Outline gives a reaction no id of its own */
    private static boolean reacted(Work work, String reaction) {
        String[] parts = reaction.split(":", 2);
        if (parts.length != 2) return false;
        String emoji = REACTIONS.get(parts[1]);
        return emoji != null
                && work.comment(id(parts[0]))
                        .filter(comment ->
                                comment.reactions().getOrDefault(emoji, Set.of()).contains(work.user()))
                        .isPresent();
    }

    private static ActionPerformer.Found found(boolean present, String nativeId) {
        return present ? new ActionPerformer.Found.Present(nativeId) : new ActionPerformer.Found.Absent();
    }

    private static boolean own(Work work, Comment comment) {
        return comment.author().equals(work.user());
    }

    /** The key decides the id, so a lookup finds the reply when the answer of Outline did not arrive. */
    static UUID replyId(String key) {
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }

    /** The lines of the text and the AI disclosure. Outline shows each as it is and reads no markup in it. */
    static List<String> paragraphs(String text) {
        var paragraphs = new ArrayList<>(
                text.lines().map(String::strip).filter(line -> !line.isEmpty()).toList());
        paragraphs.add(DISCLOSURE);
        return paragraphs;
    }

    private static @Nullable UUID id(String value) {
        try {
            var id = UUID.fromString(value);
            // Java also reads shortened groups, which are the id of nothing.
            return id.toString().equals(value) ? id : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
