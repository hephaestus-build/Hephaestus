package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation;

import java.util.Set;

/**
 * The codes that a reply delete records and counts. A metric label and a stored code take only these, so a new Slack
 * error code cannot grow the series or put a provider's free text into the record.
 */
final class SlackReplyDeleteCodes {
    static final String OTHER = "other";

    /** Every code the port names for a reply delete (#5750, #5780), and the server's own. */
    static final Set<String> KNOWN = Set.of(
            "none",
            "not_configured",
            "channel_not_found",
            "message_not_found",
            "no_active_slack_connection",
            "credential_unreadable",
            "credential_key_missing",
            "silent_mode_engaged",
            "ratelimited",
            "rate_limited",
            "team_added_to_org",
            "invalid_auth",
            "token_revoked",
            "account_inactive",
            "invalid_locator",
            "cant_delete_message",
            "not_in_channel",
            "missing_scope",
            "compliance_exports_prevent_deletion",
            "internal_error",
            "fatal_error",
            "service_unavailable",
            "request_timeout",
            "transport_failure",
            "invalid_receipt",
            "unknown");

    private SlackReplyDeleteCodes() {}

    static String of(String code) {
        return KNOWN.contains(code) ? code : OTHER;
    }
}
