package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttention;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookProperties;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookPropertiesFixture;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.InstallationWebhooksFixture;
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
        var installation = new InstallationWebhooksFixture(urls);
        var credential = new GitLabRouteCredential(WebhookPropertiesFixture.configured(
                "webhook-secret-for-project-hook-tests-0123",
                new WebhookProperties.Routing("routing-key-for-project-hook-tests-0123456", null)));
        var addresses = new GitLabHookAddresses(urls, credential, installation);
        var creation = new GitLabHookCreation(registrations, installation);
        return new GitLabWebhookService(
                beans.getBeanProvider(GitLabWebhookClient.class),
                addresses,
                creation,
                new GitLabProjectHooks(addresses, creation, registrations, monitors),
                mock(WorkspaceProviderAccounts.class),
                connections,
                mock(ConnectionSettings.class),
                registrations,
                beans.getBeanProvider(GitLabTokenLifecycleService.class),
                mock(IntegrationAttention.class),
                beans.getBeanProvider(LockProvider.class),
                new SimpleMeterRegistry());
    }
}
