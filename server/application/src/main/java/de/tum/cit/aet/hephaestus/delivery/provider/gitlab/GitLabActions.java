package de.tum.cit.aet.hephaestus.delivery.provider.gitlab;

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
 * What Hephaestus does on GitLab. It acts as the user of the connection's token, which is a bot user for a group or
 * project access token. Each role and event is as the GitLab documentation states it.
 *
 * <p>A session names a merge request as {@code <id of the project>#<iid>}, a thread by the id of its discussion, and a note by
 * its own id.
 */
@Component
public class GitLabActions implements ToolActions {
    private static final ItemKind MERGE_REQUEST = new ItemKind("scm.pull_request");
    private static final ItemKind MERGE_REQUEST_REVIEW = new ItemKind("scm.pull_request_review");
    private static final String COMMENT = "api scope, Planner role or higher";
    private static final String RESOLVE = "api scope, Developer role or higher, or author of the merge request";
    private static final Input REPLY = Input.own("reply", "The key of the reply of Hephaestus.");
    private static final Input THREAD = Input.part("thread", "The id of the thread.");

    private final GitLabThreadCalls threads;

    GitLabActions(GitLabThreadCalls threads) {
        this.threads = threads;
    }

    @Override
    public IntegrationKind tool() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public List<ActionDeclaration> actions() {
        return List.of(
                new ActionDeclaration(
                        new ActionName("WORK_COMMENT"),
                        "Merge request notes",
                        "Posts the feedback of a review on the merge request: a summary and comments on lines.",
                        new On(Set.of(MERGE_REQUEST, MERGE_REQUEST_REVIEW), "notes", Whose.ANY),
                        Set.of(Account.APP),
                        new Asked.ByServer("the feedback settings of each practice"),
                        List.of(),
                        Set.of(COMMENT),
                        Change.of(null, "WORK_COMMENT"),
                        new Proof.Marker(),
                        null,
                        Set.of("note"),
                        "One note with the summary, and one thread on the diff for each line."),
                new ActionDeclaration(
                        new ActionName("REVIEW_COMMAND_REPLY"),
                        "Note",
                        "Answers a review command that produced no feedback.",
                        new On(Set.of(MERGE_REQUEST), "thread", Whose.ANY),
                        Set.of(Account.APP),
                        new Asked.ByServer("the review command of a member"),
                        List.of(),
                        Set.of(COMMENT),
                        Change.NONE,
                        new Proof.Marker(),
                        null,
                        Set.of("note"),
                        "A note in the thread of the command."),
                new ActionDeclaration(
                        new ActionName("WORK_THREAD"),
                        "Resolve thread",
                        "Resolves the thread of a comment of Hephaestus when the problems it names are repaired.",
                        new On(Set.of(MERGE_REQUEST), "thread", Whose.OWN),
                        Set.of(Account.APP),
                        new Asked.ByServer("the review that finds the named problems repaired"),
                        List.of(),
                        Set.of(RESOLVE),
                        Change.NONE,
                        new Proof.State(true),
                        null,
                        // GitLab sends no comment event when a thread is resolved. Only a read of the thread proves it.
                        Set.of(),
                        "The thread is collapsed and shows who resolved it."),
                new ActionDeclaration(
                        new ActionName("REPLY"),
                        "Reply to thread",
                        "Answers in a thread of the merge request.",
                        new On(Set.of(MERGE_REQUEST), "thread", Whose.ANY),
                        Set.of(Account.APP),
                        new Asked.BySession(Default.ON, threads.performer(threads::reply, threads::findReply)),
                        List.of(
                                Input.part("to", "The id of the thread."),
                                Input.text(
                                        "text",
                                        "The answer. Code spans and emphasis stay. Links and lists become plain text. A mention is refused.")),
                        Set.of(COMMENT),
                        Change.of("EDIT_OWN", "REMOVE_OWN"),
                        new Proof.Marker(),
                        null,
                        Set.of("note"),
                        "A note of the account at the end of the thread."),
                new ActionDeclaration(
                        new ActionName("EDIT_OWN"),
                        "Edit note",
                        "Replaces the text of a reply that Hephaestus wrote in a thread.",
                        new On(Set.of(MERGE_REQUEST), "note", Whose.OWN),
                        Set.of(Account.APP),
                        new Asked.BySession(Default.ON, threads.performer(threads::edit, threads::findEdit)),
                        List.of(
                                REPLY,
                                Input.text(
                                        "text",
                                        "The new text. Code spans and emphasis stay. Links and lists become plain text. A mention is refused.")),
                        Set.of(COMMENT),
                        Change.NONE,
                        new Proof.Marker(),
                        null,
                        Set.of("note"),
                        "The note shows the new text and that it was edited."),
                new ActionDeclaration(
                        new ActionName("REMOVE_OWN"),
                        "Delete note",
                        "Deletes a reply that Hephaestus wrote in a thread.",
                        new On(Set.of(MERGE_REQUEST), "note", Whose.OWN),
                        Set.of(Account.APP),
                        // GitLab sends no event when a note is deleted, a thread is resolved or a reaction goes.
                        new Asked.BySession(Default.ON, threads.performer(threads::remove, threads::findRemoval)),
                        List.of(REPLY),
                        Set.of(COMMENT),
                        Change.NONE,
                        new Proof.State(true),
                        null,
                        Set.of(),
                        "The note is gone from the thread."),
                new ActionDeclaration(
                        new ActionName("RESOLVE"),
                        "Resolve thread",
                        "Resolves a thread that Hephaestus started.",
                        new On(Set.of(MERGE_REQUEST), "thread", Whose.OWN),
                        Set.of(Account.APP),
                        new Asked.BySession(Default.ON, threads.performer(threads::resolve, threads::findResolved)),
                        List.of(THREAD),
                        Set.of(RESOLVE),
                        Change.undoneBy("REOPEN"),
                        new Proof.State(true),
                        null,
                        Set.of(),
                        "The thread is collapsed and shows who resolved it."),
                new ActionDeclaration(
                        new ActionName("REOPEN"),
                        "Reopen thread",
                        "Opens a thread again that Hephaestus started and resolved.",
                        new On(Set.of(MERGE_REQUEST), "thread", Whose.OWN),
                        Set.of(Account.APP),
                        new Asked.BySession(Default.ON, threads.performer(threads::reopen, threads::findReopened)),
                        List.of(THREAD),
                        Set.of(RESOLVE),
                        Change.undoneBy("RESOLVE"),
                        new Proof.State(true),
                        null,
                        Set.of(),
                        "The thread is open again."),
                new ActionDeclaration(
                        new ActionName("REACT"),
                        "Add emoji reaction",
                        "Adds a reaction of Hephaestus to a note.",
                        new On(Set.of(MERGE_REQUEST), "note", Whose.ANY),
                        Set.of(Account.APP),
                        new Asked.BySession(Default.OFF, threads.performer(threads::react, threads::findReaction)),
                        List.of(
                                Input.part("to", "The id of the note."),
                                Input.choice("content", "The reaction.", GitLabThreadCalls.REACTIONS)),
                        Set.of(COMMENT),
                        new Change(null, new ActionName("UNREACT"), null),
                        new Proof.State(true),
                        null,
                        Set.of(),
                        "The note shows the reaction, with the account among those who reacted."),
                new ActionDeclaration(
                        new ActionName("UNREACT"),
                        "Remove emoji reaction",
                        "Removes a reaction that Hephaestus added to a note.",
                        new On(Set.of(MERGE_REQUEST), "note", Whose.OWN),
                        Set.of(Account.APP),
                        new Asked.BySession(Default.OFF, threads.performer(threads::unreact, threads::findNoReaction)),
                        List.of(Input.own("reaction", "The key of the reaction of Hephaestus.")),
                        Set.of(COMMENT),
                        Change.NONE,
                        new Proof.State(true),
                        null,
                        Set.of(),
                        "The reaction of the account is gone from the note."));
    }
}
