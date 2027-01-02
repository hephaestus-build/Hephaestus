package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebClients;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.web.reactive.function.client.ExchangeFunction;

/** What GitLab answers to a setup request. Without an answer the request keeps the real transport. */
final class GitLabSetupAnswers {
    private final AtomicReference<@Nullable ExchangeFunction> current = new AtomicReference<>();

    void answerWith(ExchangeFunction answer) {
        current.set(answer);
    }

    void clear() {
        current.set(null);
    }

    /** Every class of the shared context imports it, also a class that sets no answer. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Configuration {
        @Bean
        GitLabSetupAnswers gitLabSetupAnswers() {
            return new GitLabSetupAnswers();
        }

        @Bean
        static BeanPostProcessor answeredSetupRequests(ObjectProvider<GitLabSetupAnswers> answers) {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String name) {
                    if (!(bean instanceof GitLabWebClients clients)) return bean;
                    return (GitLabWebClients) () -> clients.builder().filter((request, next) -> {
                        ExchangeFunction answer = answers.getObject().current.get();
                        return (answer == null ? next : answer).exchange(request);
                    });
                }
            };
        }
    }
}
