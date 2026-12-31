package de.tum.cit.aet.hephaestus.actions.integrations.github;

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
 * What Hephaestus does on GitHub. The app acts as its bot account, with the token of the installation. Each permission
 * and event is as the GitHub documentation states it.
 *
 * <p>A session names a pull request as {@code <id of the repository>#<number>}, a review comment by the id in its link, and a
 * review thread by the id of its first comment.
 */
@Component
public class GitHubActions implements ToolActions {
    private static final String PULL_REQUEST = "scm.pull_request";
    private static final String PULL_REQUEST_REVIEW = "scm.pull_request_review";
    private static final String WRITE = "Pull requests: write";
    private static final Set<String> COMMENT_EVENT = Set.of("repository.pull_request_review_comment");
    private static final Set<String> REVIEW_EVENTS =
            Set.of("repository.pull_request_review", "repository.pull_request_review_comment");
    private static final Set<String> THREAD_EVENT = Set.of("repository.pull_request_review_thread");
    private static final Input REPLY = Input.own("reply", "The key of the comment or the reply of Hephaestus.");
    private static final Input PART_TO_EDIT = Input.part(
                    "part",
                    "The part of a COMMENT: summary, or n0, n1 and so on for its notes. Without it, the summary.")
            .optional();
    private static final Input PART_TO_REMOVE = Input.part(
                    "part", "The part of a COMMENT: summary, or n0, n1 and so on for its notes. Without it, all parts.")
            .optional();
    private static final Input THREAD = Input.part("thread", "The id of the first comment of the review thread.");

    private final GitHubReviewThreadCalls threads;
    private final WorkComments comments;

    GitHubActions(GitHubReviewThreadCalls threads, WorkComments comments) {
        this.threads = threads;
        this.comments = comments;
    }

    @Override
    public IntegrationKind tool() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public List<ActionDeclaration> actions() {
        return List.of(
                new ActionDeclaration(
                        new ActionName("WORK_COMMENT"),
                        "Pull request review",
                        "Posts the feedback of a review on the pull request: a summary and comments on lines.",
                        new On(Set.of(PULL_REQUEST, PULL_REQUEST_REVIEW), "review", Whose.ANY),
                        Set.of(Account.APP),
                        new Asked.ByServer("the feedback settings of each practice"),
                        List.of(),
                        Set.of(WRITE),
                        // GitHub deletes no submitted review. The same action empties its body and deletes its
                        // comments.
                        Change.of(null, "WORK_COMMENT"),
                        new Proof.Marker(),
                        null,
                        Set.of("repository.pull_request_review"),
                        "One submitted review of the app, with the summary as its body and one comment for each line."),
                new ActionDeclaration(
                        new ActionName("REVIEW_COMMAND_REPLY"),
                        "Issue comment",
                        "Answers a review command that produced no feedback.",
                        new On(Set.of(PULL_REQUEST), "conversation", Whose.ANY),
                        Set.of(Account.APP),
                        new Asked.ByServer("the review command of a member"),
                        List.of(),
                        Set.of(WRITE),
                        Change.NONE,
                        new Proof.Marker(),
                        null,
                        Set.of("repository.issue_comment"),
                        "A comment of the app in the conversation of the pull request."),
                new ActionDeclaration(
                        new ActionName("WORK_THREAD"),
                        "Resolve conversation",
                        "Resolves the review thread of a comment of Hephaestus when the problems it names are repaired.",
                        new On(Set.of(PULL_REQUEST), "review thread", Whose.OWN),
                        Set.of(Account.APP),
                        new Asked.ByServer("the review that finds the named problems repaired"),
                        List.of(),
                        Set.of(WRITE),
                        Change.NONE,
                        new Proof.State(true),
                        null,
                        Set.of("repository.pull_request_review_thread"),
                        "The thread is collapsed and shows that the app resolved it."),
                new ActionDeclaration(
                        new ActionName("COMMENT"),
                        "Pull request review",
                        "Posts a comment on the pull request: a text, notes on lines or files, or both, with one notification.",
                        new On(Set.of(PULL_REQUEST), "review", Whose.ANY),
                        Set.of(Account.APP),
                        new Asked.BySession(Default.ON, comments.post(IntegrationKind.GITHUB)),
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
                                        "The commit that the comment is about. Nothing is posted when the pull request has another one."),
                                Input.part("base", "The commit that head was compared with.")
                                        .optional(),
                                Input.part("replyTo", "The id of the comment that asked for this one.")
                                        .optional()),
                        Set.of(WRITE),
                        Change.of("EDIT_OWN", "REMOVE_OWN"),
                        new Proof.Marker(),
                        null,
                        REVIEW_EVENTS,
                        "One review of the app with the text and its comments on lines."),
                new ActionDeclaration(
                        new ActionName("REPLY"),
                        "Reply to review comment",
                        "Answers in a review thread of the pull request.",
                        new On(Set.of(PULL_REQUEST), "review thread", Whose.ANY),
                        Set.of(Account.APP),
                        new Asked.BySession(Default.ON, threads.performer(threads::reply, threads::findReply)),
                        List.of(
                                Input.part("to", "The id of the first comment of the review thread."),
                                Input.text(
                                        "text",
                                        "The answer. Code spans and emphasis stay. Links and lists become plain text. A mention is refused.")),
                        Set.of(WRITE),
                        Change.of("EDIT_OWN", "REMOVE_OWN"),
                        new Proof.Marker(),
                        null,
                        COMMENT_EVENT,
                        "A comment of the app at the end of the review thread."),
                new ActionDeclaration(
                        new ActionName("EDIT_OWN"),
                        "Edit comment",
                        "Replaces the text of a comment or a reply of Hephaestus.",
                        new On(Set.of(PULL_REQUEST), "review comment", Whose.OWN),
                        Set.of(Account.APP),
                        new Asked.BySession(
                                Default.ON,
                                comments.edit(
                                        IntegrationKind.GITHUB, threads.performer(threads::edit, threads::findEdit))),
                        List.of(
                                REPLY,
                                PART_TO_EDIT,
                                Input.text(
                                        "text",
                                        "The new text. Code spans and emphasis stay. Links and lists become plain text. A mention is refused.")),
                        Set.of(WRITE),
                        Change.NONE,
                        new Proof.Marker(),
                        null,
                        COMMENT_EVENT,
                        "The comment shows the new text and that it was edited."),
                new ActionDeclaration(
                        new ActionName("REMOVE_OWN"),
                        "Delete comment",
                        "Deletes a comment or a reply of Hephaestus. The text of a review stays as a line that says it was withdrawn.",
                        new On(Set.of(PULL_REQUEST), "review comment", Whose.OWN),
                        Set.of(Account.APP),
                        new Asked.BySession(
                                Default.ON,
                                comments.remove(
                                        IntegrationKind.GITHUB,
                                        threads.performer(threads::remove, threads::findRemoval))),
                        List.of(REPLY, PART_TO_REMOVE),
                        Set.of(WRITE),
                        Change.NONE,
                        new Proof.State(true),
                        null,
                        COMMENT_EVENT,
                        "The comment is gone from the review thread."),
                new ActionDeclaration(
                        new ActionName("RESOLVE"),
                        "Resolve conversation",
                        "Resolves a review thread that Hephaestus started.",
                        new On(Set.of(PULL_REQUEST), "review thread", Whose.OWN),
                        Set.of(Account.APP),
                        new Asked.BySession(Default.ON, threads.performer(threads::resolve, threads::findResolved)),
                        List.of(THREAD),
                        Set.of(WRITE),
                        Change.undoneBy("REOPEN"),
                        new Proof.State(true),
                        null,
                        THREAD_EVENT,
                        "The thread is collapsed and shows that the app resolved it."),
                new ActionDeclaration(
                        new ActionName("REOPEN"),
                        "Unresolve conversation",
                        "Opens a review thread again that Hephaestus started and resolved.",
                        new On(Set.of(PULL_REQUEST), "review thread", Whose.OWN),
                        Set.of(Account.APP),
                        new Asked.BySession(Default.ON, threads.performer(threads::reopen, threads::findReopened)),
                        List.of(THREAD),
                        Set.of(WRITE),
                        Change.undoneBy("RESOLVE"),
                        new Proof.State(true),
                        null,
                        THREAD_EVENT,
                        "The thread is open again."),
                new ActionDeclaration(
                        new ActionName("REACT"),
                        "Add reaction",
                        "Adds a reaction of the app to a review comment.",
                        new On(Set.of(PULL_REQUEST), "review comment", Whose.ANY),
                        Set.of(Account.APP),
                        // GitHub sends no event for a reaction, so a workspace switches it on knowingly.
                        new Asked.BySession(Default.OFF, threads.performer(threads::react, threads::findReaction)),
                        List.of(
                                Input.part("to", "The id of the review comment."),
                                Input.choice("content", "The reaction.", GitHubReviewThreadCalls.REACTIONS)),
                        Set.of(WRITE),
                        new Change(null, new ActionName("UNREACT"), null),
                        new Proof.State(true),
                        null,
                        Set.of(),
                        "The comment shows the reaction, with the app among those who reacted."),
                new ActionDeclaration(
                        new ActionName("UNREACT"),
                        "Remove reaction",
                        "Removes a reaction that Hephaestus added to a review comment.",
                        new On(Set.of(PULL_REQUEST), "review comment", Whose.OWN),
                        Set.of(Account.APP),
                        new Asked.BySession(Default.OFF, threads.performer(threads::unreact, threads::findNoReaction)),
                        List.of(Input.own("reaction", "The key of the reaction of Hephaestus.")),
                        Set.of(WRITE),
                        Change.NONE,
                        new Proof.State(true),
                        null,
                        Set.of(),
                        "The reaction of the app is gone from the comment."));
    }
}
