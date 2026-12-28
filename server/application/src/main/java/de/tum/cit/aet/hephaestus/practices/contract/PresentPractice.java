package de.tum.cit.aet.hephaestus.practices.contract;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * A practice as it is now.
 *
 * @param position its place in its group
 * @param inUse false only for a draft
 * @param state the name of its state
 * @param feedbackMode the name of the feedback mode that the practice sets, or else its group; null when both follow the
 *     default of the workspace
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
        @Nullable String feedbackMode,
        @Nullable Instant stoppedAt,
        VersionFacts current) {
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
