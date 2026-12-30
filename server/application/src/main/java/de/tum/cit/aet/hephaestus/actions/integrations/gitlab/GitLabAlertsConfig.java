package de.tum.cit.aet.hephaestus.actions.integrations.gitlab;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.actions.notification.WorkspaceAlertEmailListener.Tool;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class GitLabAlertsConfig {
    @Bean
    public static Tool gitlabAlertText() {
        var kind = IntegrationKind.GITLAB;
        return Tool.syncing(
                kind,
                "/scm",
                "token",
                "Give the token the Owner role on the group, or the Maintainer role on its projects. If the token already has one of these roles, ask your instance operator to check the server log.",
                "");
    }
}
