package de.tum.cit.aet.hephaestus.mentor.integrations.slack.channel;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackMonitoredChannel.ConsentState;
import java.util.Arrays;

/**
 * The administrator's requested outcome; delivery owns ACTIVATING and FAILED, and the end of the channel owns REVOKED
 * ({@link ConnectionChannelService#end}).
 */
public enum SlackChannelConsentTarget {
    @JsonProperty("active")
    ACTIVE,
    @JsonProperty("paused")
    PAUSED;

    public ConsentState state() {
        return ConsentState.valueOf(name());
    }

    public static boolean supports(ConsentState state) {
        return Arrays.stream(values()).anyMatch(target -> target.state() == state);
    }
}
