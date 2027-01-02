package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle;

import java.time.Duration;

public final class SlackHistory {
    /** Slack can hide messages after 90 days. Allow one day for the difference between the two clocks. */
    public static final Duration VISIBLE_HISTORY = Duration.ofDays(89);

    private SlackHistory() {}
}
