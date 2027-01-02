package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging;

import java.io.Serial;
import java.time.Duration;
import java.util.Set;

/** Raised by {@link SlackMessageService} when a Slack call fails or a delivery guard refuses it. */
public class SlackSendException extends RuntimeException {

    private static final Set<String> PROVIDER_UNAVAILABLE =
            Set.of("internal_error", "fatal_error", "service_unavailable", "request_timeout");
    private static final Set<String> UNKNOWN_OUTCOME = Set.of("transport_failure", "invalid_receipt", "unknown");
    // Slack limits a call with HTTP 429 or in the body of an HTTP 200 answer. It names the last code while it moves the
    // workspace to an organization.
    private static final Set<String> REFUSED_FOR_NOW = Set.of("ratelimited", "rate_limited", "team_added_to_org");

    public static boolean isProviderUnavailable(String slackError) {
        return PROVIDER_UNAVAILABLE.contains(slackError);
    }

    /** Nothing left: the connection ended or holds no token, or the workspace is not active. */
    public boolean isNotConnected() {
        return SlackMessageService.NO_CONNECTION.equals(slackError);
    }

    /** Slack did nothing with this call and can take the same call later. */
    public boolean isRefusedForNow() {
        return REFUSED_FOR_NOW.contains(slackError);
    }

    /** How long to wait before the same call: what Slack asked for, in whole seconds, but not less than {@code least}. */
    public Duration retryAfter(Duration least) {
        var asked = Duration.ofSeconds(Math.ceilDiv(retryAfterMillis, 1000));
        return asked.compareTo(least) > 0 ? asked : least;
    }

    public boolean isOutcomeUnknown() {
        return isProviderUnavailable(slackError) || UNKNOWN_OUTCOME.contains(slackError);
    }

    @Serial
    private static final long serialVersionUID = 1L;

    /** Sentinel for a failure for which Slack named no wait. */
    public static final long NO_WAIT_NAMED = -1L;

    private final long workspaceId;
    private final String channelId;
    private final String slackError;
    private final long retryAfterMillis;

    public SlackSendException(long workspaceId, String channelId, String slackError) {
        this(workspaceId, channelId, slackError, NO_WAIT_NAMED);
    }

    public SlackSendException(long workspaceId, String channelId, String slackError, long retryAfterMillis) {
        super("slack send failed: workspaceId=" + workspaceId + " channelId=" + channelId + " error=" + slackError);
        this.workspaceId = workspaceId;
        this.channelId = channelId;
        this.slackError = slackError;
        this.retryAfterMillis = retryAfterMillis;
    }

    public SlackSendException(long workspaceId, String channelId, String slackError, Throwable cause) {
        this(workspaceId, channelId, slackError, NO_WAIT_NAMED, cause);
    }

    public SlackSendException(
            long workspaceId, String channelId, String slackError, long retryAfterMillis, Throwable cause) {
        super(
                "slack send failed: workspaceId=" + workspaceId + " channelId=" + channelId + " error=" + slackError,
                cause);
        this.workspaceId = workspaceId;
        this.channelId = channelId;
        this.slackError = slackError;
        this.retryAfterMillis = retryAfterMillis;
    }

    public long workspaceId() {
        return workspaceId;
    }

    public String channelId() {
        return channelId;
    }

    public String slackError() {
        return slackError;
    }

    /**
     * The delay in milliseconds until Slack takes the call again, else {@link #NO_WAIT_NAMED}.
     */
    public long retryAfterMillis() {
        return retryAfterMillis;
    }
}
