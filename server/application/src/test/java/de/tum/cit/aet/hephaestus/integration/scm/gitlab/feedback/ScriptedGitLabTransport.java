package de.tum.cit.aet.hephaestus.integration.scm.gitlab.feedback;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ActiveScmConnections.ActiveScm;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.integration.core.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabWebClients;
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
            @Override
            public Object postProcessAfterInitialization(Object bean, String name) {
                if (bean instanceof GitLabWebClients clients)
                    return (GitLabWebClients) () -> clients.builder()
                            .filter((request, next) -> HOST.equals(request.url().getHost())
                                    ? gitlab.getObject().exchange(request)
                                    : next.exchange(request));
                // Route this origin's scoped and restore reads through the same scripted notes.
                if (bean instanceof GitLabGraphQlClientProvider provider
                        && !Mockito.mockingDetails(provider).isMock())
                    return mock(
                            GitLabGraphQlClientProvider.class,
                            withSettings().stubOnly().spiedInstance(provider).defaultAnswer(call -> {
                                String method = call.getMethod().getName();
                                if (method.equals("forScope")
                                        && call.getArguments().length == 3
                                        && ScriptedGitLabNotes.SERVER.equals(call.getArgument(2)))
                                    return gitlab.getObject().provider().forScope(call.<Long>getArgument(0));
                                if (method.equals("forRestoreRead")
                                        && call.<ActiveScm>getArgument(0).config()
                                                instanceof ConnectionConfig.GitLabConfig config
                                        && ScriptedGitLabNotes.SERVER.equals(config.serverUrl()))
                                    return gitlab.getObject().restoreClient();
                                return call.callRealMethod();
                            }));
                return bean;
            }
        };
    }
}
