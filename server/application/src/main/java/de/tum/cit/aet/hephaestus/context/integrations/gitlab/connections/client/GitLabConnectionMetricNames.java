package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client;

public final class GitLabConnectionMetricNames {
    /**
     * Each limit that GitLab sends, counted where the answer arrives. A call that waits here for an earlier limit sends
     * nothing and does not count.
     */
    public static final String LIMITS = "gitlab.limits.received";

    public static final String WEBHOOK_DELIVERY_FAILURES = "gitlab.webhook.delivery.failures";

    private GitLabConnectionMetricNames() {}
}
