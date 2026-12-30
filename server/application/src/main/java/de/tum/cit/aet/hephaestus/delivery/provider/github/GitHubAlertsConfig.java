package de.tum.cit.aet.hephaestus.delivery.provider.github;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.delivery.notification.WorkspaceAlertEmailListener.Tool;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class GitHubAlertsConfig {
    @Bean
    public static Tool githubAlertText() {
        var kind = IntegrationKind.GITHUB;
        return Tool.syncing(kind, "/scm", "token", "", "https://github.com/settings/installations");
    }
}
