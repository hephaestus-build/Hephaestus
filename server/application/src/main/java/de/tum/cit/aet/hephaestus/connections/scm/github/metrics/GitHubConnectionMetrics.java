package de.tum.cit.aet.hephaestus.connections.scm.github.metrics;

public final class GitHubConnectionMetrics {
    public static final String APP_SUBSCRIPTION_DRIFT = "github.app.subscription.drift";
    public static final String WEBHOOK_REDELIVERY = "github.webhook.redelivery";
    public static final String WEBHOOK_REDELIVERY_POSITION_AGE = "github.webhook.redelivery.position.age";
    public static final String WEBHOOK_UNRECOVERED = "github.webhook.unrecovered";

    private GitHubConnectionMetrics() {}
}
