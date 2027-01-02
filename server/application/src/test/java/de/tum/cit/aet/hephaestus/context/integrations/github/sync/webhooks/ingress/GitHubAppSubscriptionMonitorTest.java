package de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubAppCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.concurrent.TimeUnit;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import org.junit.jupiter.api.Test;

class GitHubAppSubscriptionMonitorTest extends BaseUnitTest {

    @Test
    void shouldReportSubscriptionDifferencesAndClearThemAfterTheAppIsFixed() throws Exception {
        // Same default_events as the guide, in an order GitHub could return.
        String expected = """
                "discussion", "discussion_comment", "projects_v2", "projects_v2_item", "projects_v2_status_update",
                "check_suite", "issue_comment", "issue_dependencies", "issues", "label", "member", "membership",
                "milestone", "organization", "pull_request", "pull_request_review", "pull_request_review_comment",
                "pull_request_review_thread", "push", "repository", "status", "sub_issues", "team"
                """;
        var meters = new SimpleMeterRegistry();
        try (var github = new MockWebServer()) {
            github.start();
            var app = GitHubAppCallsFixture.over(
                    GitHubCallsFixture.answeredBy(github.url("/").toString()));
            var monitor = new GitHubAppSubscriptionMonitor(app, meters);
            var extra = meters.get("github.app.subscription.drift")
                    .tag("change", "extra")
                    .gauge();
            var missing = meters.get("github.app.subscription.drift")
                    .tag("change", "missing")
                    .gauge();
            assertThat(extra.value()).isNaN();
            assertThat(missing.value()).isNaN();

            github.enqueue(events(expected.replace("\"push\"", "\"workflow_job\", \"check_run\", \"installation\"")));
            monitor.check();

            var request = github.takeRequest(1, TimeUnit.SECONDS);
            assertNotNull(request);
            assertThat(request.getMethod()).isEqualTo("GET");
            assertThat(request.getTarget()).isEqualTo("/app");
            assertThat(request.getHeaders().get("Authorization")).isEqualTo("Bearer app-jwt");
            assertThat(extra.value()).isEqualTo(2);
            assertThat(missing.value()).isEqualTo(1);

            for (int attempt = 0; attempt < 3; attempt++)
                github.enqueue(new MockResponse.Builder().code(502).build());
            monitor.check();
            assertThat(extra.value()).isEqualTo(2);
            assertThat(missing.value()).isEqualTo(1);

            github.enqueue(events(expected));
            monitor.check();
            assertThat(extra.value()).isZero();
            assertThat(missing.value()).isZero();
        }
    }

    private static MockResponse events(String events) {
        return new MockResponse.Builder()
                .addHeader("Content-Type", "application/json")
                .body("{\"events\":[" + events + "]}")
                .build();
    }
}
