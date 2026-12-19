package de.tum.cit.aet.hephaestus.reviews.practices.review.teamwork;

import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What the team review journey does to the product, one method for each call. A person is the account that the call is
 * made as.
 */
interface TeamReviewDriver {

    /** What a team member reads of one version's review. An anchor names an element of the version it was made on. */
    record Read(
            long practiceVersion,
            String presentation,
            String outcome,
            String summary,
            String nextStep,
            List<Anchor> anchors) {}

    record Anchor(UUID version, String element, String quote) {}

    /**
     * Everything that any read of one version gives a person: the snapshot, its normalized form, a preview, elements,
     * quotes, anchor labels and observation texts, with the state of its evidence.
     */
    record Served(
            int status, @Nullable String evidence, @Nullable String unavailableBecause, List<String> content) {}

    /** Staff create a team project and answer its id. */
    UUID createTeamProject(String name);

    /** Staff add two people of the workspace to the team and answer their account ids. */
    List<Long> twoMembers(UUID team);

    /** Staff offer the practice to the team as a review setup. */
    UUID offer(UUID team, long practice);

    /** Submits a snapshot with the link to its live source, which is for navigation and is never fetched. */
    UUID submit(long member, UUID setup, Captures.Capture capture, String snapshot, URI liveLink, UUID requestKey);

    UUID requestReview(long member, UUID version);

    /** Runs the existing review for this request, with a candidate that cites these lines. */
    void runReview(UUID review, List<Captures.Cited> cited);

    Read readInApp(long member, UUID review);

    Read readInEditor(long member, UUID review);

    long composerRuns(UUID review);

    void leave(UUID team, long member);

    /** A member of another workspace. */
    long outsider();

    int statusFor(long person, UUID review);

    /** The captured snapshot of the version, as the member downloads it. */
    String capturedSnapshot(long member, UUID version);

    void withdraw(long member, UUID version);

    Served served(long person, UUID version);

    /** The reviews that the staff result list names. */
    List<UUID> staffList();
}
