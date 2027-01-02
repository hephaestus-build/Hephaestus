package de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;

/**
 * The consent that an admin can ask for. Delivery owns ACTIVATING and FAILED, and the end of the channel owns REVOKED
 * ({@link ConnectionChannelService#end}).
 */
public enum ConnectionChannelConsentTarget {
    @JsonProperty("active")
    ACTIVE,
    @JsonProperty("paused")
    PAUSED;

    public ConsentState state() {
        return ConsentState.valueOf(name());
    }
}
