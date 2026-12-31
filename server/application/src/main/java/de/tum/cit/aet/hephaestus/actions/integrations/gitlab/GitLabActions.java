package de.tum.cit.aet.hephaestus.actions.integrations.gitlab;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.actions.declared.ActionDeclaration;
import de.tum.cit.aet.hephaestus.actions.declared.ActionDeclaration.Account;
import de.tum.cit.aet.hephaestus.actions.declared.ActionDeclaration.Asked;
import de.tum.cit.aet.hephaestus.actions.declared.ActionDeclaration.Change;
import de.tum.cit.aet.hephaestus.actions.declared.ActionDeclaration.Default;
import de.tum.cit.aet.hephaestus.actions.declared.ActionDeclaration.Input;
import de.tum.cit.aet.hephaestus.actions.declared.ActionDeclaration.On;
import de.tum.cit.aet.hephaestus.actions.declared.ActionDeclaration.Proof;
import de.tum.cit.aet.hephaestus.actions.declared.ActionDeclaration.Whose;
import de.tum.cit.aet.hephaestus.actions.declared.ActionName;
import de.tum.cit.aet.hephaestus.actions.declared.ToolActions;
import de.tum.cit.aet.hephaestus.actions.integrations.scm.WorkComments;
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
    private static final String MERGE_REQUEST = "scm.pull_request";
    private static final String MERGE_REQUEST_REVIEW = "scm.pull_request_review";
    private static final String COMMENT = "api scope, Planner role or higher";
    private static final String RESOLVE = "api scope, Developer role or higher, or author of the merge request";
    private static final Input REPLY = Input.own("reply", "The key of the comment or the reply of Hephaestus.");
    private static final Input PART_TO_EDIT = Input.part(
                    "part",
                    "The part of a COMMENT: summary, or n0, n1 and so on for its notes. Without it, the summary.")
            .optional();
    private static final Input PART_TO_REMOVE = Input.part(
                    "part", "The part of a COMMENT: summary, or n0, n1 and so on for its notes. Without it, all parts.")
            .optional();
    private static final Input THREAD = Input.part("thread", "The id of the thread.");

    private final GitLabThreadCalls threads;
    private final WorkComments comments;

    GitLabActions(GitLabThreadCalls threads, WorkComments comments) {
        this.threads = threads;
        this.comments = comments;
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
                        new ActionName("COMMENT"),
                        "Merge request notes",
                        "Posts a comment on the merge request: a text, notes on lines or files, or both, with one notification.",
                        new On(Set.of(MERGE_REQUEST), "notes", Whose.ANY),
                        Set.of(Account.APP),
                        new Asked.BySession(Default.ON, comments.post(IntegrationKind.GITLAB)),
                        List.of(
                                Input.text(
                                                "text",
                                                "The text of the comment. Code spans and emphasis stay. Links and lists become plain text. A mention is refused.")
                                        .optional(),
                                Input.notes(
                                                "notes",
                                                "A JSON list of at most 30 notes. Each has path and text, and for a note on a line also line, side (OLD or NEW) and, for a range, start.")
                                        .optional(),
                                Input.part(
                                        "head",
                                        "The commit that the comment is about. Nothing is posted when the merge request has another one."),
                                Input.part("base", "The commit that head was compared with."),
                                Input.part("replyTo", "The id of the comment that asked for this one.")
                                        .optional()),
                        Set.of(COMMENT),
                        Change.of("EDIT_OWN", "REMOVE_OWN"),
                        new Proof.Marker(),
                        null,
                        Set.of("note"),
                        "One note with the text, and one thread on the diff for each line."),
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
                        "Replaces the text of a comment or a reply of Hephaestus.",
                        new On(Set.of(MERGE_REQUEST), "note", Whose.OWN),
                        Set.of(Account.APP),
                        new Asked.BySession(
                                Default.ON,
                                comments.edit(
                                        IntegrationKind.GITLAB, threads.performer(threads::edit, threads::findEdit))),
                        List.of(
                                REPLY,
                                PART_TO_EDIT,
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
                        "Deletes a comment or a reply of Hephaestus.",
                        new On(Set.of(MERGE_REQUEST), "note", Whose.OWN),
                        Set.of(Account.APP),
                        // GitLab sends no event when a note is deleted, a thread is resolved or a reaction goes.
                        new Asked.BySession(
                                Default.ON,
                                comments.remove(
                                        IntegrationKind.GITLAB,
                                        threads.performer(threads::remove, threads::findRemoval))),
                        List.of(REPLY, PART_TO_REMOVE),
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
