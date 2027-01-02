package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * The milestone of a pull request, merge request or issue.
 *
 * @param state OPEN or CLOSED
 * @param url null for a milestone that is not in the repository of the work, such as a GitLab group milestone
 */
public record WorkMilestoneDTO(
        @NonNull String title,
        @NonNull String state,
        @Nullable Instant dueOn,
        @Nullable String url) {}
