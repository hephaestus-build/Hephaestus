package de.tum.cit.aet.hephaestus.delivery.scm.gitlab.feedback;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.client.GitLabClient;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.client.GitLabWebClients;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import java.net.URI;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;

/**
 * Every context built on {@code BaseIntegrationTest} reaches the GitLab at {@link ScriptedGitLabNotes#SERVER} through
 * {@link ScriptedGitLabNotes}: its REST calls and GraphQL documents answer from there, so the application's own
 * writers, readers and action adapters act on a GitLab the test reads. Every other server keeps the real transport.
 */
@TestConfiguration(proxyBeanMethods = false)
@Profile("!live")
public class ScriptedGitLabTransport {

    private static final String HOST = URI.create(ScriptedGitLabNotes.SERVER).getHost();

    @Bean
    ScriptedGitLabNotes scriptedGitLab() {
        // The guard serves only the fake's own summary channel, which this transport never uses.
        return new ScriptedGitLabNotes(mock(OutboundEgressGuard.class));
    }

    @Bean
    static BeanPostProcessor scriptedGitLabExchange(ObjectProvider<ScriptedGitLabNotes> gitlab) {
        return new BeanPostProcessor() {
            // Before Spring puts a proxy around the client, because a double copies the client itself.
            @Override
            public Object postProcessBeforeInitialization(Object bean, String name) {
                if (bean instanceof GitLabClient client
                        && !Mockito.mockingDetails(client).isMock())
                    return mock(
                            GitLabClient.class,
                            withSettings().stubOnly().spiedInstance(client).defaultAnswer(call -> {
                                Object given = call.callRealMethod();
                                return given instanceof GitLabCalls.Access access
                                                && ScriptedGitLabNotes.SERVER.equals(access.serverUrl())
                                        ? GitLabCallsFixture.withGraphQlOf(
                                                gitlab.getObject().graphQl(), access)
                                        : given;
                            }));
                return bean;
            }

            @Override
            public Object postProcessAfterInitialization(Object bean, String name) {
                if (bean instanceof GitLabWebClients clients)
                    return (GitLabWebClients) () -> clients.builder()
                            .filter((request, next) -> HOST.equals(request.url().getHost())
                                    ? gitlab.getObject().exchange(request)
                                    : next.exchange(request));
                return bean;
            }
        };
    }
}
