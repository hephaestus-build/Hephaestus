package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress;

import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookRoutingProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.InstanceWebhooksFixture;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** The webhooks of GitLab on a mocked client, for a test of another package. */
public final class GitLabWebhookSetupFixture {
    private GitLabWebhookSetupFixture() {}

    public static GitLabWebhookSetup setup(GitLabWebhookClient client, PublicApiUrls urls) {
        var token = new GitLabWebhookSecretToken(
                new WebhookRoutingProperties("routing-key-for-project-hook-tests-0123456", null));
        return new GitLabWebhookSetup(
                client,
                new GitLabWebhookAddresses(urls, token, new InstanceWebhooksFixture(urls)),
                new SimpleMeterRegistry());
    }
}
