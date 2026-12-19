package de.tum.cit.aet.hephaestus.work.integration.submission;

import java.time.Period;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * How long a workspace keeps the work that its project teams submitted (ADR 0165, policy P4).
 *
 * @param keepAfterProjectEnd how long after the default project end a team's submitted work is kept. Each version ends
 *     at the start of the day after the default project end plus this period (UTC), and never later than 365 days after
 *     its submission. A change applies to later submissions, and to stored versions when a workspace admin sets the
 *     default project end again. It must not be negative; {@code P0D} keeps the work until the end of the day of the
 *     default project end.
 */
@ConfigurationProperties(prefix = "hephaestus.team-work")
public record TeamWorkRetentionProperties(
        @DefaultValue("P6M") Period keepAfterProjectEnd) {
    private static final long MAX_MONTHS = 120;
    private static final int MAX_DAYS = 3660;

    public TeamWorkRetentionProperties {
        if (keepAfterProjectEnd.isNegative()) {
            throw new IllegalArgumentException("hephaestus.team-work.keep-after-project-end must not be negative");
        }
        if (unsupported(keepAfterProjectEnd)) {
            throw new IllegalArgumentException("hephaestus.team-work.keep-after-project-end must be one number of"
                    + " years, months or days, and at most 10 years");
        }
    }

    /** One unit only, and at most 10 years in that unit, so no value overflows a date and the Helm schema can say it. */
    @SuppressWarnings("JavaPeriodGetDays") // The days part is bounded on its own, beside the years and the months.
    private static boolean unsupported(Period period) {
        int units =
                (period.getYears() != 0 ? 1 : 0) + (period.getMonths() != 0 ? 1 : 0) + (period.getDays() != 0 ? 1 : 0);
        return units > 1 || period.toTotalMonths() > MAX_MONTHS || period.getDays() > MAX_DAYS;
    }
}
