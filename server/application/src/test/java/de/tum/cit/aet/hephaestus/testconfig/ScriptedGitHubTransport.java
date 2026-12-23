package de.tum.cit.aet.hephaestus.testconfig;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webclient.WebClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;

/**
 * Every context built on {@code BaseIntegrationTest} reaches GitHub's GraphQL endpoint through {@link ScriptedGitHub}, so
 * the application's own senders, schedulers and listeners write to a provider the test reads. Live tests keep the real
 * network.
 */
@TestConfiguration(proxyBeanMethods = false)
@Profile("!live")
public class ScriptedGitHubTransport {

    @Bean
    ScriptedGitHub scriptedGitHub() {
        return new ScriptedGitHub();
    }

    @Bean
    WebClientCustomizer scriptedGitHubAnswers(ScriptedGitHub github) {
        return builder -> builder.filter(github.answers());
    }
}
