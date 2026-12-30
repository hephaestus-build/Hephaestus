package de.tum.cit.aet.hephaestus.mentor.metrics;

public final class MentorMetrics {

    /**
     * A mentor authority guard that a writer held, by guard, and by whether a later read found it free or it stayed
     * held.
     */
    public static final String AUTHORITY_BUSY = "mentor.authority.busy";

    /**
     * A review call that the AI provider failed: no connection, a stall, HTTP 408, 429 or 5xx, or a pause of the
     * connection after such failures. The board owns the call. It counts
     * while the request still waits for the provider. The call also counts as {@code passing} in {@link
     * #REVIEW_CALL_REFUSED}.
     */
    public static final String PROVIDER_UNAVAILABLE = "mentor.request.provider.unavailable";

    /** Deletes of Hephaestus's own Slack replies for an erasure, by {@code outcome} and {@code code}. */
    public static final String ERASED_REPLY_DELETES = "person.data.slack.reply.deletes";

    private MentorMetrics() {}
}
