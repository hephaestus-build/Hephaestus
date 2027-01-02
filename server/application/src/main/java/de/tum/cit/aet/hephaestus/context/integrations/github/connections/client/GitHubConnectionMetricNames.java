package de.tum.cit.aet.hephaestus.context.integrations.github.connections.client;

public final class GitHubConnectionMetricNames {
    public static final String APP_SUBSCRIPTION_DRIFT = "github.app.subscription.drift";

    /** Each limit that GitHub sends, counted where the answer arrives. A call that waits here for one does not count. */
    public static final String LIMITS = "github.limits.received";

    /** Daily comparisons of the connected installations with GitHub, by result. */
    public static final String UNINSTALL_CHECKS = "github.uninstall.checks";

    public static final String WEBHOOK_REDELIVERY = "github.webhook.redelivery";
    public static final String WEBHOOK_REDELIVERY_POSITION_AGE = "github.webhook.redelivery.position.age";
    public static final String WEBHOOK_UNRECOVERED = "github.webhook.unrecovered";

    private GitHubConnectionMetricNames() {}
}
