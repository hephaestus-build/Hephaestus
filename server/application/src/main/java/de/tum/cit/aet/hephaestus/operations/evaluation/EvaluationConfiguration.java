package de.tum.cit.aet.hephaestus.operations.evaluation;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.LoginProviderQuery;
import de.tum.cit.aet.hephaestus.platform.evaluation.ConditionalOnEvaluation;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationCredentials;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationProperties;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.util.List;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@ConditionalOnEvaluation
@EnableConfigurationProperties(EvaluationProperties.class)
class EvaluationConfiguration {

    private static final String FAKE_CREDENTIAL = "hephaestus-evaluation";
    private static final List<String> PROVIDER_SECRETS = List.of(
            "hephaestus.contributors.github.token",
            "hephaestus.integration.github.app.client-secret",
            "spring.mail.password");

    EvaluationConfiguration(Environment environment, EvaluationCredentials credentials) {
        Binder binder = Binder.get(environment);
        if (!binder.bind("hephaestus.integration.github.app.private-key", String.class)
                        .orElse("")
                        .isBlank()
                || !binder.bind("hephaestus.integration.github.app.private-key-location", String.class)
                        .orElse("")
                        .isBlank()) {
            throw new IllegalStateException("Controlled clock cannot run with a GitHub App private key");
        }
        for (String key : PROVIDER_SECRETS) {
            if (isCredential(binder.bind(key, String.class).orElse(""))) {
                throw new IllegalStateException("Controlled clock cannot run with a provider credential: " + key);
            }
        }
        if (credentials.hasLoginSecretOtherThan(FAKE_CREDENTIAL)) {
            throw new IllegalStateException("Controlled clock cannot run with an OAuth client secret");
        }
    }

    private static boolean isCredential(String value) {
        return !value.isBlank() && !value.equals(FAKE_CREDENTIAL);
    }

    @Bean
    SmartInitializingSingleton evaluationLoginCredentialCheck(
            LoginProviderQuery loginProviders, OrganizationJobs organizations) {
        return () -> {
            if (organizations.all().stream()
                    .anyMatch(organization -> organization.bind().call(loginProviders::hasStoredProvider))) {
                throw new IllegalStateException("Controlled clock cannot run with stored login credentials");
            }
        };
    }
}
