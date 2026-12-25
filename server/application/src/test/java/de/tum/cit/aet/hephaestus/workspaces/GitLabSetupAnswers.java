package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.connections.provider.gitlab.client.GitLabWebClients;
import de.tum.cit.aet.hephaestus.testconfig.CurrentTest;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.web.reactive.function.client.ExchangeFunction;

/** What GitLab answers to a setup request of one test. Without an answer the request keeps the real transport. */
public final class GitLabSetupAnswers {
    private final Map<String, ExchangeFunction> answers = new ConcurrentHashMap<>();

    void answerWith(ExchangeFunction answer) {
        answers.put(CurrentTest.id(), answer);
    }

    void clear() {
        answers.remove(CurrentTest.id());
    }

    @TestConfiguration(proxyBeanMethods = false)
    public static class Configuration {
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
                        @Nullable
                        ExchangeFunction answer = answers.getObject().answers.get(CurrentTest.id());
                        return (answer == null ? next : answer).exchange(request);
                    });
                }
            };
        }
    }
}
