package de.tum.cit.aet.hephaestus.operations.installation.configuration;

import de.tum.cit.aet.hephaestus.platform.persistence.DatabaseMigration;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Profiles;

public final class ProductionConfigurationEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (!environment.acceptsProfiles(Profiles.of("prod"))) return;
        var evaluator = new ConfigurationReadinessEvaluator(environment);
        List<ConfigurationFactDTO> facts = environment.acceptsProfiles(Profiles.of(DatabaseMigration.PROFILE))
                ? evaluator.evaluateMigration()
                : evaluator.evaluateDeployment();
        List<ConfigurationFactDTO> failures = facts.stream()
                .filter(fact -> fact.requirement() == ConfigurationRequirement.REQUIRED)
                .filter(fact -> fact.status() == ConfigurationStatus.ACTION_REQUIRED)
                .toList();
        if (failures.isEmpty()) return;
        String diagnosis = failures.stream()
                .map(fact -> " - [" + fact.id() + "] " + fact.explanation() + " Set " + fact.subject() + ". "
                        + fact.documentationUrl())
                .collect(Collectors.joining("\n"));
        // Boot drops log records until logging is set up, which is after this step. It prints the exception.
        throw new IllegalStateException(
                "Production configuration validation failed with " + failures.size() + " problem(s):\n" + diagnosis);
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
