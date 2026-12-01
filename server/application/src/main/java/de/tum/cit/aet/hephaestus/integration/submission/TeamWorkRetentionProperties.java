package de.tum.cit.aet.hephaestus.integration.submission;

import java.time.Period;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * How long a course keeps the work that its project teams submitted (ADR 0165, policy P4).
 *
 * @param keepAfterCourseEnd how long after the course end a team's submitted work is kept. Each version ends at the
 *     start of the day after the course end plus this period (UTC), and never later than 365 days after its submission.
 *     A change applies to later submissions, and to stored versions when staff set the course end again. It must not be
 *     negative; {@code P0D} keeps the work until the end of the course-end day.
 */
@ConfigurationProperties(prefix = "hephaestus.team-work")
public record TeamWorkRetentionProperties(
        @DefaultValue("P6M") Period keepAfterCourseEnd) {
    public TeamWorkRetentionProperties {
        if (keepAfterCourseEnd.isNegative()) {
            throw new IllegalArgumentException("hephaestus.team-work.keep-after-course-end must not be negative");
        }
    }
}
