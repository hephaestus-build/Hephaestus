package de.tum.cit.aet.hephaestus.mentor.runtime;

/** The two scheduled passes, in order, for a test that requests a review through the app. */
public record ReviewTick(MentorReviewPass intake, MentorReviewRunner runner) {
    public void run() {
        intake.run();
        runner.tick();
    }
}
