package de.tum.cit.aet.hephaestus.context.integrations.gitlab.commands;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.AlertTool;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class GitLabAlertsConfig {
    @Bean
    public static AlertTool gitlabAlertText() {
        var kind = IntegrationKind.GITLAB;
        return AlertTool.syncing(
                kind,
                "token",
                "Give the token the Owner role on the group, or the Maintainer role on its projects. If the token already has one of these roles, ask your instance operator to check the server log.",
                "");
    }
}
