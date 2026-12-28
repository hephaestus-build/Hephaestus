package de.tum.cit.aet.hephaestus.practices.contract;

import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * A practice as it is now.
 *
 * @param position its place in its group
 * @param inUse false only for a draft
 * @param state the name of its state
 * @param feedbackMode how the practice chooses its feedback mode
 * @param stoppedAt the last stop, retained when the practice resumes
 * @param current the version that the practice has now, which can be newer than the version of a result
 */
public record PresentPractice(
        long id,
        String slug,
        int position,
        @Nullable Group group,
        boolean inUse,
        String state,
        String kind,
        boolean stopped,
        PracticeFeedbackMode feedbackMode,
        @Nullable Instant stoppedAt,
        VersionFacts current) {
    public PresentPractice {
        Objects.requireNonNull(feedbackMode);
    }

    public boolean stoppedSince(Instant since) {
        return stopped || (stoppedAt != null && !stoppedAt.isBefore(since));
    }

    /** @param position its place among the groups of the workspace */
    public record Group(
            String slug,
            String name,
            int position,
            @Nullable String description,
            @Nullable String icon,
            @Nullable String color,
            boolean shown) {}
}
