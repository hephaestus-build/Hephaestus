package de.tum.cit.aet.hephaestus.context.integrations.github.commands;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.notifications.WorkspaceAlertEmailListener.Tool;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class GitHubAlertsConfig {
    @Bean
    public static Tool githubAlertText() {
        var kind = IntegrationKind.GITHUB;
        return Tool.syncing(kind, "token", "", "https://github.com/settings/installations");
    }
}
