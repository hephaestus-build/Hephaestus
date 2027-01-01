package de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class GitHubWebhookEventNamesTest extends BaseUnitTest {

    @ParameterizedTest
    @CsvSource({
        "pull_request, pull_request",
        "PULL_REQUEST, pull_request",
        "workflow_run, workflow_run",
        "Workflow_Run, workflow_run",
        "an_event_of_a_sender, other"
    })
    void shouldLabelOnlyKnownEventNames(String event, String label) {
        assertThat(GitHubWebhookEventNames.metricLabel(event)).isEqualTo(label);
    }
}
