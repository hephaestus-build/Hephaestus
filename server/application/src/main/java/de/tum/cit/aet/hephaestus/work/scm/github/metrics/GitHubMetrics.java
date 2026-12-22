package de.tum.cit.aet.hephaestus.work.scm.github.metrics;

public final class GitHubMetrics {

    public static final String GITHUB_GRAPHQL_RATELIMIT_LAST_QUERY_COST = "github.graphql.ratelimit.last_query_cost";
    public static final String GITHUB_GRAPHQL_RATELIMIT_LIMIT = "github.graphql.ratelimit.limit";
    public static final String GITHUB_GRAPHQL_RATELIMIT_POINTS_LIMIT = "github.graphql.ratelimit.points.limit";
    public static final String GITHUB_GRAPHQL_RATELIMIT_POINTS_REMAINING = "github.graphql.ratelimit.points.remaining";
    public static final String GITHUB_GRAPHQL_RATELIMIT_POINTS_USED = "github.graphql.ratelimit.points.used";
    public static final String GITHUB_GRAPHQL_RATELIMIT_REMAINING = "github.graphql.ratelimit.remaining";
    public static final String GITHUB_GRAPHQL_RATELIMIT_SECONDS_UNTIL_RESET =
            "github.graphql.ratelimit.seconds_until_reset";
    public static final String GITHUB_GRAPHQL_RATELIMIT_USED = "github.graphql.ratelimit.used";
    public static final String GITHUB_SYNC_ERRORS_TOTAL = "github.sync.errors.total";
    public static final String GITHUB_WEBHOOK_REDELIVERY = "github.webhook.redelivery";
    public static final String GITHUB_APP_SUBSCRIPTION_DRIFT = "github.app.subscription.drift";
    public static final String GITHUB_WEBHOOK_UNRECOVERED = "github.webhook.unrecovered";
    public static final String GITHUB_WEBHOOK_REDELIVERY_POSITION_AGE = "github.webhook.redelivery.position.age";
    /** Daily comparisons of the connected installations with GitHub, by result. */
    public static final String GITHUB_UNINSTALL_CHECKS_TOTAL = "github.uninstall.checks.total";

    public static final String GITHUB_MISFILED_WORK = "github.misfiled.work";

    private GitHubMetrics() {}
}
