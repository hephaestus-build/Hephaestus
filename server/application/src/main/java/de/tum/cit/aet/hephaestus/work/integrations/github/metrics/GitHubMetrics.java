package de.tum.cit.aet.hephaestus.work.integrations.github.metrics;

public final class GitHubMetrics {

    /** Reads of GitHub that failed, by category. Connections counts the limits: {@code github.limits.received}. */
    public static final String GITHUB_SYNC_ERRORS_TOTAL = "github.sync.errors.total";

    private GitHubMetrics() {}
}
