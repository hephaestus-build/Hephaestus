package de.tum.cit.aet.hephaestus.delivery.provider.outline;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionDeclaration;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionDeclaration.Account;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionDeclaration.Asked;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionDeclaration.Change;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionDeclaration.Default;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionDeclaration.Input;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionDeclaration.On;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionDeclaration.Proof;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionDeclaration.Whose;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionName;
import de.tum.cit.aet.hephaestus.delivery.declared.ToolActions;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * What Hephaestus does in Outline. It acts as the user of the workspace's API key. A workspace gave the key to mirror
 * collections, so each action is off until an admin switches it on.
 *
 * <p>A session names a document and a comment by their ids. Only the comment that starts a thread can be resolved, and
 * Hephaestus starts none, so no action resolves a thread.
 */
@Component
public class OutlineActions implements ToolActions {
    private static final ItemKind DOCUMENT = new ItemKind(ItemKind.DOCUMENT);
    private static final Input REPLY = Input.own("reply", "The key of the reply of Hephaestus.");

    private final OutlineCommentCalls comments;

    OutlineActions(OutlineCommentCalls comments) {
        this.comments = comments;
    }

    @Override
    public IntegrationKind tool() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public List<ActionDeclaration> actions() {
        return List.of(
                new ActionDeclaration(
                        new ActionName("REPLY"),
                        "Reply to comment",
                        "Answers in a comment thread of the document.",
                        new On(Set.of(DOCUMENT), "comment thread", Whose.ANY),
                        Set.of(Account.APP),
                        new Asked.BySession(Default.OFF, comments.performer(comments::reply, comments::findReply)),
                        List.of(
                                Input.part("to", "The id of the comment that starts the thread."),
                                Input.text("text", "The answer. Outline shows it as plain text.")),
                        needs("comments.create", "comments.info"),
                        Change.of("EDIT_OWN", "REMOVE_OWN"),
                        new Proof.NativeId(true),
                        null,
                        Set.of(),
                        "A comment of the key's user at the end of the thread."),
                new ActionDeclaration(
                        new ActionName("EDIT_OWN"),
                        "Edit comment",
                        "Replaces the text of a reply that Hephaestus wrote in a comment thread.",
                        new On(Set.of(DOCUMENT), "comment", Whose.OWN),
                        Set.of(Account.APP),
                        new Asked.BySession(Default.OFF, comments.performer(comments::edit, comments::findEdit)),
                        List.of(REPLY, Input.text("text", "The new text. Outline shows it as plain text.")),
                        needs("comments.update", "comments.info"),
                        Change.NONE,
                        new Proof.NativeId(true),
                        null,
                        Set.of(),
                        "The comment shows the new text."),
                new ActionDeclaration(
                        new ActionName("REMOVE_OWN"),
                        "Delete comment",
                        "Deletes a reply that Hephaestus wrote in a comment thread.",
                        new On(Set.of(DOCUMENT), "comment", Whose.OWN),
                        Set.of(Account.APP),
                        new Asked.BySession(Default.OFF, comments.performer(comments::remove, comments::findRemoval)),
                        List.of(REPLY),
                        needs("comments.delete", "comments.info"),
                        Change.NONE,
                        new Proof.State(true),
                        null,
                        Set.of(),
                        "The comment is gone from the thread."),
                new ActionDeclaration(
                        new ActionName("REACT"),
                        "Add reaction",
                        "Adds a reaction of Hephaestus to a comment.",
                        new On(Set.of(DOCUMENT), "comment", Whose.ANY),
                        Set.of(Account.APP),
                        new Asked.BySession(Default.OFF, comments.performer(comments::react, comments::findReaction)),
                        List.of(
                                Input.part("to", "The id of the comment."),
                                Input.choice(
                                        "content",
                                        "The reaction.",
                                        OutlineCommentCalls.REACTIONS.keySet().stream()
                                                .sorted()
                                                .toList())),
                        needs("comments.add_reaction", "comments.info"),
                        new Change(null, new ActionName("UNREACT"), null),
                        new Proof.State(true),
                        null,
                        Set.of(),
                        "The comment shows the reaction, with the key's user among those who reacted."),
                new ActionDeclaration(
                        new ActionName("UNREACT"),
                        "Remove reaction",
                        "Removes a reaction that Hephaestus added to a comment.",
                        new On(Set.of(DOCUMENT), "comment", Whose.OWN),
                        Set.of(Account.APP),
                        new Asked.BySession(
                                Default.OFF, comments.performer(comments::unreact, comments::findNoReaction)),
                        List.of(Input.own("reaction", "The key of the reaction of Hephaestus.")),
                        needs("comments.remove_reaction", "comments.info"),
                        Change.NONE,
                        new Proof.State(true),
                        null,
                        Set.of(),
                        "The reaction of the key's user is gone from the comment."));
    }

    /** An API key without scopes has all of them. */
    private static Set<String> needs(String... methods) {
        return Set.of(methods);
    }
}
