package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging;

import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMetrics.MembershipStatus;
import java.io.Serial;
import org.jspecify.annotations.Nullable;

/** Slack did not provide enough information to decide whether a sender is a full member. */
public final class SlackMembershipUnavailableException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final boolean withoutToken;

    public SlackMembershipUnavailableException(MembershipStatus status, @Nullable Throwable cause) {
        super("Slack membership lookup failed: " + status.reason(), cause);
        withoutToken = status == MembershipStatus.CREDENTIAL;
    }

    /** Whether Slack refused the token, or there was no token to ask with. Then Slack takes no message either. */
    public boolean isWithoutToken() {
        return withoutToken;
    }
}
