package de.tum.cit.aet.hephaestus.reviews.review.teamwork;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What the team review journey does to the product, one method for each call. A person is the account that the call is
 * made as.
 */
interface TeamReviewDriver {

    /** The one observation that a team member reads of a version's review, in the app or in the editor. */
    record Read(UUID observation, String outcome, String summary, List<Anchor> anchors) {}

    /** An element of the version that the observation cites, by the label that the version's index gave it. */
    record Anchor(UUID version, String element, @Nullable String label) {}

    /** The read of the teams that a person's editor may act for, in every workspace: it answers 200 to anyone. */
    String EDITOR_TEAMS = "editor teams";

    /** What one read gives a person: its status and every text in its body, whatever the status. */
    record Answer(int status, List<String> texts) {}

    /** Staff create a team project and answer its id. */
    UUID createTeamProject(String name);

    /** Staff add two people of the workspace to the team and answer their account ids. */
    List<Long> twoMembers(UUID team);

    /** Staff offer the practice to the team as a review setup. */
    UUID offer(UUID team, long practice);

    /**
     * Submits a snapshot from the member's editor, with the link to its live source. The first submission starts the
     * team's item; each later one is a version of that item.
     */
    UUID submit(long member, Captures.Capture capture, String snapshot, URI liveLink, UUID requestKey);

    UUID requestReview(long member, UUID version);

    /** Runs the existing review for this request, with a candidate that cites these lines. */
    void runReview(UUID review, List<Captures.Cited> cited);

    Read readInApp(long member, UUID review);

    Read readInEditor(long member, UUID review);

    void leave(UUID team, long member);

    /** A member of another workspace. */
    long outsider();

    /** The workspace admin who set the team up, who is not a member of it. */
    long staff();

    int statusFor(long person, UUID review);

    /** The captured snapshot of the version, as the member downloads it. */
    String capturedSnapshot(long member, UUID version);

    void withdraw(long member, UUID version);

    /** The comparison state of the review with its baseline, as the member reads it. */
    String comparison(long member, UUID review);

    /**
     * Every read of the team's work that the person can make, by name: the lists of versions, reviews and decisions,
     * each version, and for each review its observations, comparison, discussion, detail and coverage. If the person
     * paired an editor, also the editor's team list, team, latest review for the first submission's source key and
     * each review in the editor.
     */
    Map<String, Answer> reads(long person);
}
