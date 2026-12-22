package de.tum.cit.aet.hephaestus.delivery.scm.gitlab.feedback;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebClients;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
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
                                if (method.equals("forWrites")) {
                                    var scoped = ((GitLabGraphQlClientProvider) call.getMock())
                                            .forScope(call.<Long>getArgument(0));
                                    // The scripted client sends no HTTP attempt that could ask the guard.
                                    if (Mockito.mockingDetails(scoped).isMock()) return scoped;
                                }
                                if (method.equals("forRestoreRead")
                                        && call.<SourceAccess>getArgument(0)
                                                        .source()
                                                        .kind()
                                                == IntegrationKind.GITLAB
                                        && ScriptedGitLabNotes.SERVER.equals(call.<SourceAccess>getArgument(0)
                                                .source()
                                                .serverUrl()))
                                    return gitlab.getObject().restoreClient();
                                return call.callRealMethod();
                            }));
                return bean;
            }
        };
    }
}
