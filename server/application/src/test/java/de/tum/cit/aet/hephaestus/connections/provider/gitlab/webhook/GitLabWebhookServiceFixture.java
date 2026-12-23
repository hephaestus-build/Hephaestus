package de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential.GitLabTokenLifecycleService;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookProperties;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookPropertiesFixture;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.InstanceWebhooksFixture;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorSources;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Optional;
import net.javacrumbs.shedlock.core.LockProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** The webhook service on stored connections and a mocked GitLab, for a test of another package. */
public final class GitLabWebhookServiceFixture {

    private GitLabWebhookServiceFixture() {}

    public static GitLabWebhookService service(
            GitLabWebhookClient client,
            PublicApiUrls urls,
            ConnectionService connections,
            ProviderResourceRegistrations registrations,
            RepositoryMonitorSources monitors) {
        var beans = new StaticListableBeanFactory();
        beans.addBean("client", client);
        LockProvider locks = configuration -> Optional.of(() -> {});
        beans.addBean("locks", locks);
        var installation = new InstanceWebhooksFixture(urls);
        var credential = new GitLabWebhookSecretToken(WebhookPropertiesFixture.configured(
                "webhook-secret-for-project-hook-tests-0123",
                new WebhookProperties.Routing("routing-key-for-project-hook-tests-0123456", null)));
        var addresses = new GitLabWebhookAddresses(urls, credential, installation);
        var creation = new GitLabWebhookCreation(registrations, installation);
        return new GitLabWebhookService(
                beans.getBeanProvider(GitLabWebhookClient.class),
                addresses,
                creation,
                new GitLabProjectWebhooks(addresses, creation, registrations, monitors),
                mock(WorkspaceProviderAccounts.class),
                connections,
                registrations,
                beans.getBeanProvider(GitLabTokenLifecycleService.class),
                mock(ConnectionProblemService.class),
                beans.getBeanProvider(LockProvider.class),
                new SimpleMeterRegistry());
    }
}
