package de.tum.cit.aet.hephaestus.context.integrations.github.actions;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.actions.spi.AlertTool;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class GitHubAlertsConfig {
    @Bean
    public static AlertTool githubAlertText() {
        var kind = IntegrationKind.GITHUB;
        return AlertTool.syncing(kind, "token", "", "https://github.com/settings/installations");
    }
}
